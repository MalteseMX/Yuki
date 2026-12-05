# Yuki 分阶段研发计划（TODO）

本文档维护项目的分阶段实施计划与状态跟踪。架构约束、表结构、事件契约与接口定义分别以以下文档为准：

- 架构与模块边界：[architecture.md](./architecture.md)
- 存储与 Schema 设计：[schema-design.md](./schema-design.md)
- Kafka / SSE / Redis 事件契约：[event-contracts.md](./event-contracts.md)
- REST 与 SSE 接口契约：[api-contracts.md](./api-contracts.md)

---

## 技术栈与架构红线

- **后端底座**：Java 21（虚拟线程）+ Spring Boot `4.1.1` + Jackson 3 + jOOQ `3.21.5`（从真实 PostgreSQL 反向工程）+ Flyway + Testcontainers
- **基础设施**：PostgreSQL 17（`wal_level=logical`）+ Debezium CDC（Outbox Event Router）+ Redis 7 + Apache Kafka（KRaft）+ ClickHouse `25.8` + Elasticsearch 8（IK + kNN）+ Temporal + RustFS（S3 兼容）
- **10 模块严格 DAG**：
  - `common`（零框架，仅 JDK + slf4j）
  - `domain`（零框架，仅依赖 `common`）
  - 五大平级业务/适配库：`persistence`、`memory`、`audit`、`execution`、`agent`（均仅依赖 `domain` 与 `common`，禁止互相直接依赖）
  - 两个可执行应用：`api`、`worker`（`api` 独立持有 `error` / `response` / `exception` / `web`）
  - `migrations`（纯 Flyway SQL）
- **核心边界**：
  - `agent` 仅负责 6 步 Agent Loop、Context、Reminder、Compact、LLM Gateway（SSE/熔断/限流/TCC 计费）及 Reviewer/Curator 的 LLM 实现；
  - `execution` 承接全部工具调度与执行（`DefaultToolDispatcher`、Schema/AVC/Review 门控、PTC `ProgramJournal`、`js_runtime` gRPC、工作区文件系统、Telegram/Discord `send_message`、`delegate_tasks`、MCP/Tavily、云桌面控制面占位）；
  - 客户端全面采用 **POST + HTTP SSE**（Redis Stream + `Last-Event-ID` 断点续传）；不建空 `gateway` 模块，云桌面热点画面流未来独立部署 `desktop-gateway`。

---

## Phase 0：文档规范、基础设施与 Maven 骨架

- [x] **核心设计文档落定**
  - [x] `docs/todo.md`（本文件）
  - [x] `docs/architecture.md`
  - [x] `docs/schema-design.md`
  - [x] `docs/event-contracts.md`
  - [x] `docs/api-contracts.md`
- [x] **仓库协作规范**
  - [x] 参照 `HyperLLM` 编写根目录 `AGENTS.md`、`CONTRIBUTING.md`、`.env.example`
- [x] **基础设施 Compose 与初始化脚本**
  - [x] 编写 `docker-compose.yaml`：`postgres`（`wal_level=logical` + `max_slot_wal_keep_size`）、`redis`、`kafka`（KRaft）、`debezium`（Kafka Connect）、`clickhouse`、`rustfs`、`temporal`、`temporal-ui`、`elasticsearch`（含 IK 初始化）
  - [x] 编写 `infra/debezium/outbox-connector.json` 与 `infra/debezium/register-connector.sh`（Outbox EventRouter SMT + `debezium_heartbeat`）
  - [x] 编写 `infra/clickhouse/init.sql`（`llm_span_log`、`tool_call_log`、`audit_log` + 小时级成本物化视图 + RustFS 归档指针）
  - [x] 编写 `infra/elasticsearch/mappings/`（全局 `episodic`、`summary`、`context` 索引映射与别名脚本）
- [x] **Maven 多模块底座**
  - [x] 升级 `backend/pom.xml` 继承 `spring-boot-starter-parent:4.1.1`，统一管理 10 个子模块与 BOM（jOOQ、AWS SDK v2、Temporal SDK、Resilience4j、gRPC、Testcontainers）
  - [x] 添加 Maven Wrapper（`backend/mvnw`、`backend/mvnw.cmd`）
  - [x] 为 `backend/persistence/pom.xml` 配置 `jooq-codegen` Profile（直连 PG 反向工程至 `persistence/jooq`）

**验收标准**：`docker compose up -d` 全部依赖容器健康；`./mvnw validate` 通过。

---

## Phase 1：基础层（`common` + `migrations` + `domain` + `persistence`）

- [x] **`common`（仅 JDK + slf4j）**
  - [x] `logging`：`LogFields`、`LogContext`（`traceId`、`userId`、`conversationId`、`runId`）
  - [x] `pagination`：`PageRequest`、`PageResult`、`SortOrder`
  - [x] `crypto`：`CredentialCipher`（AES-GCM）、`TokenEstimator`、`PathNormalizer`（防目录穿越）
  - [x] `redis`：`RedisKeys`（SSE Stream、节点唤醒通道、限流桶、策略版本、桌面 Ticket）
  - [x] `kafka`：`KafkaTopics`、`KafkaConsumerGroups`、`KafkaPartitionKeys`
  - [x] `event`：`EventEnvelope`、`EventType`、`SchemaVersion`
- [x] **`migrations`（Flyway `V1__init.sql`）**
  - [x] 账号安全：`user_accounts`、`admin_accounts`、`user_sessions`、`oauth_identities`
  - [x] 对话与日程：`folders`、`conversations`、`messages`、`schedules`
  - [x] Agent 与编排：`agent_profiles`、`agent_runs`、`context_items`、`context_checkpoints`、`tool_calls`、`agent_program_steps`
  - [x] 全局记忆（按 `user_id`）：`core_memory_sections`、`core_memory_entries`、`core_memory_revisions`、`episodic_memories`、`epoch_summaries`、`epoch_summary_chunks`
  - [x] 工作区与外部扩展：`workspace_nodes`、`channel_bindings`、`media_assets`、`mcp_servers`
  - [x] 计费与 TCC 预冻结：`credit_accounts`、`credit_reservations`、`credit_ledger`、`model_providers`、`model_prices`
  - [x] 风控、审计与 Debezium CDC Outbox：`risk_policies`、`audit_events`、`outbox_events`（同事务 `INSERT + DELETE` 零膨胀）、`debezium_heartbeat`
  - [x] 云桌面预留：`desktop_sandboxes`
- [x] **`domain`（仅依赖 `common`）**
  - [x] `domain/shared`：`WireEnum`、`WireEnums`、`DomainPreconditions`、`Money`（微美元）、`TokenUsage`、`ReasoningEffort`、`JsonObject`
  - [x] 各子域 `record`、`New*` 命令与 `*Repository` / Port 接口：`account`、`conversation`、`agent`、`tool`、`memory`、`workspace`、`channel`、`billing`、`catalog`、`risk`、`audit`、`desktop`
- [x] **`persistence`（jOOQ）**
  - [x] 对真实 PG 执行 Flyway 后运行 `./mvnw -Pjooq-codegen -pl persistence generate-sources`
  - [x] 实现 `JooqSupport` 与各 `Jooq*Repository`（含 `OutboxRepository` 的同事务 `INSERT + DELETE` 零膨胀写入、TCC 冻结行锁、`workspace_nodes` 树查询）
  - [x] 补齐 PostgreSQL Testcontainers 集成测试

**验收标准**：`./mvnw -pl common,migrations,domain,persistence test` 全部通过。

---

## Phase 2：认证、TCC 计费账本与弹性 LLM Gateway

- [ ] **`api` 契约底座与鉴权**
  - [ ] 建立 `api/error`、`api/response`、`api/exception`、`api/web`（`RequestIdFilter`）
  - [ ] 实现 JWT（Access + Refresh）鉴权、初始管理员引导、Provider/Model 价格管理 CRUD
- [ ] **TCC 预扣计费（`agent` / `persistence` / `worker`）**
  - [ ] 实现 `CreditService`：`reserve()`（按预估 Token 原子冻结）→ `settle()`（按实际 `usage` 多退少补写 `credit_ledger` + 幂等键）→ `release()`（失败释放）
  - [ ] 在 `worker` 增加超期冻结单对账清理任务
- [ ] **LLM Gateway 与 Responses SSE 客户端（`agent`）**
  - [ ] 基于 JDK 21 `HttpClient` 实现无状态 OpenAI Responses API 流式客户端（`store=false`、`include=["reasoning.encrypted_content"]`、`prompt_cache_key`）
  - [ ] 接入 Resilience4j（多 Key/多 Provider 轮询、熔断器、自动 Fallback）
  - [ ] 基于 Redis + Lua 实现 **RPM + TPM 双层分布式限流**（预扣 + 实耗回调修正）
  - [ ] 实现 `BillingLlmClient` 装饰器（主对话计费，Compact/Reviewer/Curator 记账不扣用户余额）

**验收标准**：20 线程并发压测 TCC 扣费零透支；SSE 断包解析、推理密文回放、熔断切备线路单测全绿。

---

## Phase 3：ChatGPT 式流式对话循环 + Temporal + POST/SSE 推送

- [ ] **认知循环引擎（`agent`）**
  - [ ] `ContextAssembler`（Step 1：会话 L0 组装、推理密文原样保真、图片 Base64 水合）
  - [ ] `ReminderBuilder`（Step 2：本地时间、运行中插话、日程触发、全局 L1 Delta、500 步软警告）
  - [ ] `ContextCompactor`（Step 3：80% 阈值同步自压缩，安全切分不拆断工具调用对，递增 `epoch`）
  - [ ] `AgentLoopEngine`（Step 4–6：流式推字，经 `domain.tool.ToolDispatcher` 派发工具，原子持久化结构化消息与上下文）
- [ ] **Temporal Durable Workflow（`worker`）**
  - [ ] 实现 `ConversationLoopWorkflow`（`conversation-loop:{uid}:{convId}`）：插话 Signal 缓冲、取消 Signal、2s Heartbeat、80 步 `ContinueAsNew`、15m 空闲休眠
  - [ ] 实现 Kafka `yuki.conversation.dispatch` Consumer → Temporal `SignalWithStart` 幂等派发（承接 Debezium WAL 推送）
- [ ] **POST + SSE 推流与断点续传（`api`）**
  - [ ] 实现文件夹/会话 CRUD、`POST /conversations/{id}/messages`、`POST /runs/{runId}/cancel`
  - [ ] 实现 `GET /conversations/{id}/runs/{runId}/stream` 与 `GET /events/stream`（虚拟线程 `SseEmitter`）
  - [ ] 接入 **Redis Stream（短期缓冲）+ 节点级单一 Redis Pub/Sub 唤醒**，支持 `Last-Event-ID` 断点续传

**验收标准**：多 Tab 并发流式对话互不阻塞；断网重连不丢字；运行中可插话/取消；重启 `worker` 后 Temporal 自动续跑。

---

## Phase 4：工具调度框架 + 工作区文件树（`execution`）+ `frontend/web` MVP

- [ ] **统一工具调度框架（`execution`）**
  - [ ] 实现 `ToolRegistry` 与 `DefaultToolDispatcher`（JSON Schema 校验 → AVC/Review 门控钩子 → 虚拟线程并发执行 → `tool_calls` 持久化）
- [ ] **持久化工作区文件系统（`execution` + `api`）**
  - [ ] 实现 `ManagedWorkspaceFileSystem`（PG `workspace_nodes` + RustFS 对象存储 + ETag 乐观锁）
  - [ ] 注册内置工作区工具：`workspace_list`、`workspace_read`、`workspace_write`、`workspace_edit`、`workspace_delete`、`workspace_grep`
  - [ ] 写操作后推送 `workspace.tree.changed` 至用户 SSE 流
  - [ ] 暴露工作区目录树、文件读写、搜索、上传下载 REST 接口
  - [ ] 落地 `DisabledDesktopProvider` 占位实现（受 `yuki.desktop.enabled` 控制）
- [ ] **Web 工作台前端（`frontend/web`）**
  - [ ] 初始化 Vite + React + TypeScript + Tailwind + shadcn/ui + Zustand + TanStack Query
  - [ ] 实现深色三栏 + 顶部浏览器式多 Tab 布局（左侧图标栏：对话 / 文件 / 日程 / 扩展 / 搜索）
  - [ ] 对话视图：快捷操作、文件夹、最近会话；流式 Markdown/表格/代码高亮、折叠式 `调用工具 xxx >` 卡片、模型与推理强度选择
  - [ ] 文件树视图：懒加载工作区树（按后缀区分图标）、右键菜单、主区文件 Tab（Markdown 预览编辑、CSV 表格视图）、SSE `workspace.tree.changed` 实时热刷新

**验收标准**：在对话中让 Agent 编写 `weekly-plan.md` 与 `reading-list.csv`，左侧文件树实时刷新，点击即可在主区 Tab 预览和编辑。

---

## Phase 5：全局记忆（L1–L3）+ Kafka 管线 + 日程与外部渠道推送

- [ ] **Debezium CDC → Kafka 异步骨干（`infra` + `worker`）**
  - [ ] 执行 `infra/debezium/register-connector.sh` 验证 `outbox_events` WAL 事件经 EventRouter 自动分发至 `yuki.conversation.dispatch`、`yuki.memory.index`、`yuki.channel.outbound`
  - [ ] 配置消费端幂等去重、退避重试与 DLQ 死信路由
- [ ] **全局记忆与混合检索（`memory` + `agent` + `execution` + `worker`）**
  - [ ] 全局 L1 Core Memory CRUD + `rev` 增量追踪 + 可选工作区 `MEMORY.md` / `PROFILES.md` 投影
  - [ ] 全局 L2 Episodic Memory + 回合结束 Temporal 异步 `CurateGlobalMemoryActivity`（PG 咨询锁防并发覆盖 + Top-30 标签复用 + `supersedes_id` 冲突更新）
  - [ ] 全局 L3 跨会话摘要 Worker（Epoch 关闭/归档后生成 Markdown 分段摘要与明细块）
  - [ ] Kafka Consumer 消费 `yuki.memory.index` → 限速 Embedding → Bulk 写 ES（支持 Index Alias 零停机重建 + ES 不可用降级 PG）
  - [ ] 在 `execution` 注册 `memory_search`（ES BM25 + kNN → RRF 融合排序）与 `conversation_detail_search`
- [ ] **日程调度与 Telegram / Discord 推送（`execution` + `worker` + `frontend/web`）**
  - [ ] 实现 `ScheduleTriggerWorkflow` 与 Temporal Schedule CRUD，支持新建/续写会话
  - [ ] 实现 `TelegramChannelAdapter` 与 `DiscordChannelAdapter`
  - [ ] 在 `execution` 实现 `send_message` 工具（写 Outbox → Kafka `yuki.channel.outbound` → Consumer 推送，处理 429 限流与频控）
  - [ ] 在 `frontend/web` 完成日程 Tab 与外部渠道绑定设置页

**验收标准**：会话 A 提及的长期偏好在新会话 B 中通过 `memory_search` 准确召回；日程到点自动运行并将报告推送至 Telegram/Discord。

---

## Phase 6：多 Agent 编排 + PTC 代码编排 + 双层安全风控

- [ ] **多 Agent 编排（`execution` + `agent` + `worker` + `frontend/web`）**
  - [ ] 实现 `agent_profiles` 管理（内置 `researcher`/`coder`/`writer`/`reviewer`，支持解析工作区 `AGENTS.md`）
  - [ ] 在 `execution` 实现 `delegate_tasks` 编排工具（`parallel`/`sequential`、最大深度 `maxDepth`、子 Agent 工具白名单与模型配置）
  - [ ] 在 `worker` 的 `ConversationLoopWorkflow` 中通过 Temporal `ChildWorkflow`（`SubAgentWorkflow`）实现并行扇出与 `Promise.allOf` 扇入汇聚，父取消级联中止所有子 Agent
  - [ ] SSE 事件透传 `root_run_id` / `parent_run_id` / `agent_role`，前端渲染可展开的多 Agent 协作进度树
- [ ] **PTC 代码编排与幂等日志（`execution`）**
  - [ ] 对接 `sandbox/js_runtime` 实现 `grpc-java` 双向流 `ExecuteProgram` 客户端与 `run_code` 工具
  - [ ] 实现 `ProgramJournal`（`agent_program_steps` + 确定性 UUIDv5 `ReserveToolCall` + `outcome_unknown` 防重放）
- [ ] **双层风控与扩展工具（`audit` + `agent` + `execution`）**
  - [ ] 在 `audit` 实现内存读写锁 `PolicyCache`（静态 AVC：单用户覆盖、工具黑名单、调用上限、参数正则、动态升级审核）+ Redis Pub/Sub 热同步
  - [ ] 在 `agent` 实现 `LlmToolReviewer`（Fail-Closed）并接入 `DefaultToolDispatcher`
  - [ ] 在 `execution` 接入 MCP Java SDK 与 Tavily 搜索工具

**验收标准**：主 Agent 并发派发 3 个子 Agent 协同调研并写入工作区，前端实时可见 3 棵并行轨迹树，点击停止全链路级联取消；高危调用被 AVC/Review 拦截并记审计。

---

## Phase 7：ClickHouse 分析看板、全链路追踪与性能优化

- [ ] **ClickHouse 分析与冷热分层（`audit` + `worker` + `api`）**
  - [ ] Kafka Consumer 消费 `yuki.telemetry.raw` 攒批写入 ClickHouse（`llm_span_log`、`tool_call_log`、`audit_log`）
  - [ ] 脱敏后的原始 LLM 请求/响应压缩归档至 RustFS，并将 `archive_bucket/key/offset/length` 回写 ClickHouse
  - [ ] 提供统计与审计查询接口：TTFT P50/P95/P99、Prompt Cache 命中率、按模型/Agent 角色的成本归因、千万级审计多维检索
- [ ] **全链路可观测与多级缓存**
  - [ ] 接入 OpenTelemetry（`TraceId` 贯通 Web SSE → `api` → Kafka → Temporal Parent/Child → LLM SSE → Rust gRPC）
  - [ ] 接入 Micrometer + Prometheus，沉淀 Grafana Dashboard JSON 至 `infra/grafana/`
  - [ ] 为模型路由、定价、Agent Profile 补齐 Caffeine + Redis Pub/Sub 多级缓存

**验收标准**：Jaeger/Tempo 完整呈现多 Agent 火焰图；ClickHouse 聚合查询与审计检索 < 200ms。

---

## Phase 8（按需启用）：云桌面与独立热点网关

- [ ] 激活 `execution` 中的 E2B `DesktopProvider`、Restic DEK 加密备份与 `WorkspaceSyncService`（与 `ManagedWorkspaceFileSystem` 双向同步）
- [ ] 独立部署轻量无状态 **`desktop-gateway`** 进程（只连 Redis 验 Ticket、零 DB 依赖，Netty 或 Go 透传 `/ws/rfb` + `/ws/control`，复用 `sandbox/daemon`）
- [ ] 在 `frontend/web` 主区新增「云桌面 Tab」（`@novnc/novnc` + `AcceptSetDesktopSize` 动态分辨率 + 观察/接管切换）
