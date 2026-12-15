# Yuki 分阶段研发计划（TODO）

本文档维护项目的分阶段实施计划与状态跟踪。架构约束、表结构、事件契约与接口定义分别以以下文档为准：

- 架构与模块边界：[architecture.md](./architecture.md)
- 存储与 Schema 设计：[schema-design.md](./schema-design.md)
- Kafka / WebSocket / Redis 事件契约：[event-contracts.md](./event-contracts.md)
- REST 与 WebSocket 接口契约：[api-contracts.md](./api-contracts.md)

---

## 技术栈与架构红线

- **后端底座**：Java 21（虚拟线程）+ Spring Boot `4.1.1` + Jackson 3（`camelCase` JSON）+ jOOQ `3.21.5`（从真实 PostgreSQL 反向工程）+ Flyway + Testcontainers
- **基础设施**：PostgreSQL 17（`wal_level=logical`）+ Debezium CDC（Outbox Event Router）+ Redis 7 + Apache Kafka（KRaft）+ ClickHouse `25.8` + Elasticsearch 8（IK + kNN）+ Temporal + RustFS（S3 兼容）
- **客户端**：移动端 `frontend/app`（Expo React Native + 原生 VNC 模块）与 Web 端 `frontend/web`（视觉与交互保持一致；当前阶段聚焦后端实现，暂不改动前端 UI）
- **10 模块严格 DAG**：
  - `common`（零框架，仅 JDK + slf4j）
  - `domain`（零框架，仅依赖 `common`）
  - 五大平级业务/适配库：`persistence`、`memory`、`audit`、`execution`、`agent`（均仅依赖 `domain` 与 `common`，禁止互相直接依赖）
  - 两个可执行应用：`api`、`worker`（`api` 独立持有 `error` / `exception` / `web`）
  - `migrations`（纯 Flyway SQL）
- **核心边界**：
  - `agent` 仅负责 6 步 Agent Loop、Context、Reminder、Compact、LLM Gateway（Responses SSE / 熔断 / 限流 / TCC 计费）及 Reviewer/Curator 的 LLM 实现；
  - `execution` 承接全部工具调度与执行（`DefaultToolDispatcher`、Schema/AVC/Review 门控、内置 `send_message`、工作区文件工具、记忆读写工具、`spawn_subagent`、PTC `ProgramJournal`、`js_runtime` gRPC、MCP/Tavily、`DisabledDesktopProvider`）；
  - 客户端实时事件采用 **用户级 WebSocket（`/api/v1/ws`）+ 离线增量同步（`/sync/bootstrap` & `/sync/delta`）**；云桌面高带宽画面流（`/ws/rfb` + `/ws/control`）未来独立部署无状态 `desktop-gateway`。

---

## Phase 0：文档规范、基础设施与 Maven 骨架

- [x] **核心设计文档落定**（`docs/todo.md`、`docs/architecture.md`、`docs/schema-design.md`、`docs/event-contracts.md`、`docs/api-contracts.md`）
- [x] **仓库协作规范**（`AGENTS.md`、`CONTRIBUTING.md`、`.env.example`）
- [x] **基础设施 Compose 与初始化脚本**（`docker-compose.yaml`、Debezium Outbox Connector、ClickHouse、Elasticsearch IK Mappings、Postgres/Temporal init）
- [x] **Maven 多模块底座**（Spring Boot `4.1.1`、Java 21、`mvnw`、jOOQ `3.21.5` codegen Profile）

---

## Phase 1：多 Assistant 领域底座与 PostgreSQL Schema 对齐（`common` + `migrations` + `domain` + `persistence`）

- [x] **`common` 基础工具层**（`logging`、`pagination`、`crypto`、`redis`、`kafka`、`event`）
- [x] **契约与 Schema 迁移至多 Assistant 个人助手模型**
  - [x] 更新 `common`：`KafkaTopics`（`yuki.assistant.dispatch`、`yuki.memory.index`、`yuki.push.outbound`、`yuki.telemetry.raw`）、`EventType`、`RedisKeys`（`ws:ticket`、`ws:user` Pub/Sub）
  - [x] 更新 `migrations`（对齐多 Assistant Schema：`user_accounts` 扩充 `username`/TOTP/`local_db_key`、`user_sessions` 设备字段、`user_devices`、`assistant_templates`、`assistants`、`messages` 含 `client_msg_id`/`sender_type`/`reply_to_seq`、`assistant_schedules`、`assistant_webhooks`、按 `assistant_id` 隔离的四层记忆与 `workspace_nodes`、`credit_accounts`/`credit_ledger` 微美元字段与 `desktop_sandboxes`）
  - [x] 对真实 PostgreSQL 17 重新运行 Flyway + `./mvnw -Pjooq-codegen -pl persistence generate-sources`
  - [x] 更新 `domain` 与 `persistence`：`Assistant`、`AssistantTemplate`、`AssistantMessage`、`AssistantSchedule`、`AssistantWebhook`、`UserDevice`、`AgentRun`、`ContextItem`、`WorkspaceNode` 及对应 `Jooq*Repository` + Testcontainers 集成测试

**验收标准**：`./mvnw -pl common,migrations,domain,persistence test` 全绿；jOOQ 生成代码与 `V1` / `V2` 迁移脚本严格一致。

---

## Phase 2：认证安全、TCC 计费账本与弹性 LLM Gateway

- [x] **弹性 LLM Gateway（`agent`）**
  - [x] 无状态 OpenAI Responses API 流式客户端（`store=false`、`reasoning.encrypted_content`、Base64 图片校验）
  - [x] Resilience4j 多 Provider 轮询、熔断与自动 Fallback
  - [x] Redis + Lua RPM/TPM 双层分布式限流（真实 Redis 7 Testcontainers 已验证）
  - [x] `BillingLlmClient` TCC 预冻结/实结/释放装饰器 + `worker` 超期冻结对账
- [x] **对齐 `frontend/app` 认证与计费 REST 契约（`api`）**
  - [x] `api` 采用默认 `camelCase` JSON + 直出资源体与 `{ code, error }` 错误格式 + `GET /healthz`（同步改造 `frontend/app` 协议字段为 `camelCase`）
  - [x] 完善核心 `/api/v1/auth/*` 与 `/api/v1/me/*`（`identifier` 登录、`username` 注册、多设备 Session 管理、`/auth/local-key`、`/auth/ws-ticket`、`/devices/{id}/push-token`、`/interests`；TOTP/邮箱验证/OAuth 绑定按需补齐）
  - [x] 完善 `/api/v1/credits/account`、`GET /api/v1/credits/summary`（月度每日热力图）与 `GET /api/v1/credits/ledger`

**验收标准**：`frontend/app` 登录/注册/刷新 Token/个人资料/余额页与 `yuki-api` 100% 协议兼容。

---

## Phase 3：多 Assistant 认知循环 + Temporal + WebSocket 实时推送与增量同步

- [x] **认知循环引擎适配多 Assistant（`agent`）**
  - [x] `ContextAssembler`、`ReminderBuilder`、`ContextCompactor`、`AgentLoopEngine` 切换为按 `assistant_id` 驱动（助手回复经 `send_message` 工具发送，不再强绑定流式正文气泡）
- [x] **Temporal Durable Workflow（`worker`）**
  - [x] 实现 `AssistantLoopWorkflow`（`assistant-loop:{uid}:{assistantId}`）：消息短窗合并（`coalesce_ms`）、插话 Signal 缓冲、取消 Signal、审批决议 Signal、2s Heartbeat、80 步 `ContinueAsNew`、15m 空闲休眠
  - [x] 实现 Kafka `yuki.assistant.dispatch` Consumer → Temporal `SignalWithStart` 幂等派发（承接 Debezium WAL 推送）
- [x] **实时 WebSocket Hub 与离线增量同步（`api` + `worker`）**
  - [x] 在 `api` 实现 `/api/v1/ws?ticket=...` WebSocket Hub（Redis 一次性 Ticket 鉴权、25s `ping`/`pong`、`ack_read`、基于 Redis Pub/Sub `yuki:{env}:ws:user:{userId}` 跨节点推送）
  - [x] 实现 `GET /api/v1/sync/bootstrap`、`GET /api/v1/sync/delta`、多助手 CRUD（含内置模板）、消息收发（`clientMsgId` 幂等）、已读游标更新、`POST /api/v1/runs/{runId}/cancel` 与 `POST /api/v1/approvals/{approvalId}/decide`

**验收标准**：多设备同时在线实时收发 `message.created` 与 `assistant.status`；断网重连经 `/sync/delta` 零丢消息；重启 `worker` 后 Temporal 自动续跑。

---

## Phase 4：工具调度框架 + 内置 `send_message` + 助手工作区与媒体资产（`execution` + `api` + `worker`）

- [x] **统一工具调度框架（`execution`）**：`DefaultToolRegistry`、`JsonSchemaValidator`、`DefaultToolDispatcher`（Schema → AVC → Fail-Closed Reviewer → `tool_calls` 持久化）与 `DisabledDesktopProvider`
- [x] **适配多 Assistant 的内置工具与媒体接口**
  - [x] 实现核心内置工具 `send_message`（持久化结构化消息、更新 `last_seq`/`unread_count`、广播 WS `message.created`、离线写入 `push.outbound` Outbox）
  - [x] `ManagedWorkspaceFileSystem` 与 6 个 `workspace_*` 工具切换为按 `assistant_id` 隔离
  - [x] 实现媒体预签名分片上传与下载接口（`/api/v1/media/uploads/init`、`.../parts/{partNumber}`、`.../complete`、`DELETE .../uploads/{assetId}`、`/api/v1/media/{assetId}/url`）与 `StorageMediaHydrator`（从 RustFS 读取并转 Base64 供 LLM 视觉理解）
  - [x] 实现 `/api/v1/assistants/{id}/desktop*` 占位接口（关闭时返回 `501 desktop_disabled`）与 `GET /api/v1/tools`

**验收标准**：用户发消息后助手自主调用工具并经 `send_message` 实时推送多模态消息气泡到端侧；图片附件经 Base64 水合进入 LLM 上下文。

---

## Phase 5：分助手四层记忆（L1–L3）+ Debezium/Kafka 管线 + 日程与入站 Webhook

- [x] **Debezium CDC → Kafka 异步骨干配置与消费幂等（`infra` + `worker`）**
  - [x] 核验 [outbox-connector.json](../infra/debezium/outbox-connector.json) 与 [register-connector.sh](../infra/debezium/register-connector.sh) 对 `assistant.dispatch`、`memory.index`、`push.outbound` 三条路由及 `V1__init.sql` 字段映射一致（实机启动 Compose 后按脚本注册即可）
  - [x] 配置消费端 Redis `event_id` 24h 幂等去重、异常处理与 DLQ 死信路由（`yuki.assistant.dispatch.dlq`、`yuki.memory.index.dlq`、`yuki.push.outbound.dlq`）
- [x] **分助手记忆与混合检索（`memory` + `agent` + `execution` + `worker`）**
  - [x] L1 Core Memory CRUD（`/api/v1/assistants/{id}/core-memory`）+ `core_memory_rev` Delta 注入（`CoreMemoryDeltaService`）+ 工具 `core_memory_upsert` / `core_memory_delete`
  - [x] L2 Episodic Memory + 回合结束异步 `MemoryCurator`（PG 咨询锁 `pg_advisory_xact_lock` 防并发覆盖 + Top-30 标签复用 + `supersedes_id` 冲突更新）
  - [x] L3 历史 Epoch 摘要服务（`EpochSummaryService` + `MarkdownSummaryChunker` 生成分段摘要与切片）
  - [x] Kafka Consumer 消费 `yuki.memory.index` → 官方 OpenAI SDK Embedding（+ Redis 24h 缓存）→ 官方 ES 8 SDK Bulk 写 ES（按 `assistant_id` 路由与过滤隔离 + ES 不可用降级 PG）
  - [x] 在 `execution` 注册 `memory_search`（ES BM25 + kNN → 确定性 RRF）与 `conversation_detail_search`
- [x] **主动唤醒与离线推送（`api` + `worker`）**
  - [x] 实现 Temporal Native Schedules（`api` 写 `assistant.schedule.sync` Outbox → Debezium → `worker` `TemporalScheduleManager` 同步 Temporal `ScheduleClient` → 到点触发 `ScheduleTriggerWorkflow`）与日程 CRUD（`cron` / `once` / `interval`，支持全局 `/api/v1/schedules` 与单助手查询）
  - [x] 实现多入站 Webhook CRUD、令牌轮换与公开触发端点 `POST /api/v1/hooks/{token}`
  - [x] 实现 Kafka `yuki.push.outbound` Consumer（`PushOutboundConsumer` + `ExpoPushDeliveryClient` 移动端离线 Push 通知）

**验收标准**：助手在长对话压缩后仍通过 `memory_search` 准确召回历史事实；定时日程与外部 Webhook 到点自动唤醒助手并主动给用户发消息。

---

## Phase 6：轻量 Sub-Agent 派生 + PTC 代码编排 + 双层安全风控 + MCP/Tavily

- [x] **轻量 Sub-Agent 派生 + 分级审批 + PTC 代码编排 + 双层风控 + MCP/Tavily**
  - [x] 在 `execution` 实现 `spawn_subagent` 工具（`parallel` / `sequential`、`maxDepth = 1` 强制封顶、派发时签发最小权限范围、硬禁止 `send_message` 与写长期记忆）
  - [x] 在 `worker` 实现 Temporal `ChildWorkflow`（`SubAgentWorkflow`）并行扇出与 `Promise.allOf` 扇入汇聚、越界权限 Signal 上报主助手审批、主 Run 取消级联中止全部子分身，成本按 `root_run_id` 归因
  - [x] 实现三层审批链路：内存静态 AVC（`PolicyCache`）→ 上下文隔离 `LlmToolReviewer` 自动审批（Fail-Closed）→ 敏感/不可逆操作落库 `tool_approvals`（冻结 `arguments_sha256`）并在聊天气泡插入 `approval_request` 选项卡 + `POST /api/v1/approvals/{approvalId}/decide` 唤醒 Temporal 续跑
- [x] **PTC 代码编排与幂等日志（`sandbox/js_runtime` + `execution`）**
  - [x] 实现 Rust `sandbox/js_runtime`（Tonic gRPC 双向流 + Boa JS 引擎 + 循环/递归/超时安全限制）与 `proto/js_runtime.proto`，并在 `execution` 对接 `grpc-java` 双向流 `ExecuteProgram` 客户端（`GrpcJsRuntimeClient`）与 `run_code` 工具
  - [x] 实现 `ProgramJournal`（`agent_program_steps` + 确定性 UUIDv5 `reserveToolCall` + `outcome_unknown` 防重放）
- [x] **双层风控与扩展工具（`audit` + `agent` + `execution` + `api`）**
  - [x] 在 `audit` 实现内存读写锁 `PolicyCache`（静态 AVC）+ Redis Pub/Sub 热同步 + 管理端策略与审计接口（`/api/v1/admin/risk/policy`、`/api/v1/admin/audit/logs`）
  - [x] 在 `agent` 实现 Fail-Closed `LlmToolReviewer` 并接入 `DefaultToolDispatcher`
  - [x] 在 `execution` 接入个人 HTTP MCP Server 客户端（`HttpMcpClient` + SSRF 防护）与 Tavily 联网检索（`web_search`），完善 `/api/v1/mcp-servers` CRUD 与 `/api/v1/tools` 动态工具清单

**验收标准**：主助手并行派发子分身完成多源调研并汇总回复，取消主 Run 立即级联终止所有子分身；PTC 沙箱安全编排工具调用；高危调用被 AVC/Reviewer 拦截并记审计。

---

## Phase 7：ClickHouse 分析看板、全链路追踪与性能优化

- [x] **ClickHouse 分析与冷热分层（`audit` + `worker` + `api`）**
  - [x] Kafka Consumer 消费 `yuki.telemetry.raw` 攒批写入 ClickHouse（`llm_span_log`、`tool_call_log`、`audit_log`）
  - [x] 脱敏后的原始 LLM 请求/响应压缩归档至 RustFS，并将 `archive_bucket/key/offset/length` 回写 ClickHouse
  - [x] 提供管理后台分析与审计检索接口（TTFT P50/P95/P99、Prompt Cache 命中率、按助手与模型成本归因）
- [x] **全链路可观测与多级缓存**
  - [x] 接入 OpenTelemetry（`TraceId` 贯通 WebSocket/REST → `api` → Debezium/Kafka → Temporal Parent/Child → LLM SSE → Rust gRPC）
  - [x] 接入 Micrometer + Prometheus，沉淀 Grafana Dashboard JSON 至 `infra/grafana/`
  - [x] 为模型路由、定价、助手模板补齐 Caffeine + Redis Pub/Sub 多级缓存

**验收标准**：Tracing 完整呈现主助手与 Sub-Agent 火焰图；ClickHouse 聚合查询与审计检索 < 200ms。

---

## Phase 8（按需启用）：云桌面与独立热点网关

- [x] 激活 `execution` 中的 E2B `DesktopProvider`（含 `local` 本地模式）、每沙箱 AES-256 DEK 封装 + Restic 加密快照、工作区双向增量同步、4 个内置云桌面工具（`desktop_open`、`desktop_exec`、`desktop_screenshot`、`desktop_sync`）与 `worker` 空闲自动休眠清理器（`IdleDesktopReaper`）
- [x] 实现独立轻量无状态 **`desktop-gateway`** 模块（`backend/desktop-gateway`，默认 `:8085`，零数据库依赖，仅连 Redis 7 验 Ticket 与订阅 `yuki:{env}:desktop:evict` 即时踢线，透传 `/ws/rfb` + `/ws/control`）及沙箱侧 Go 守护进程 `sandbox/daemon`（`:6080`）与 `sandbox/e2b` 镜像脚本
- [x] 对齐控制面 API（`GET/DELETE /desktop`、`POST /desktop/start`、`POST /desktop/pause`，默认 `yuki.desktop.enabled=false` 时保持 `501 desktop_disabled`）与 `frontend/app` 原生 `yuki-vnc` 契约（`frontend/web` 按当前范围跳过）
