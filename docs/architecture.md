# Yuki 系统架构与模块边界

## 1. 产品定位与范围

Yuki 是一个可自部署、长期在线的多助手（Multi-Assistant）个人 AI Agent 平台，面向移动端（`frontend/app`）、Web 端（`frontend/web`）与跨平台桌面端（`frontend/desktop`，Tauri v2，复用 `frontend/web` 界面）提供一致的长期陪伴与自主执行体验：

- **多 Assistant 独立体**：每个用户可基于内置模板或自定义人设创建多个独立助手（`Assistant`），各自拥有独立人格（`system_prompt`）、模型与推理配置、消息时间线、分层长期记忆、定时日程、入站 Webhook 与持久化工作区。
- **事件驱动 IM 交互模型**：客户端通过长连接 WebSocket（`/api/v1/ws`）与增量同步（`/sync/bootstrap`、`/sync/delta`）实时收发气泡消息；助手在认知循环内通过内置 `send_message` 工具主动向用户发送消息（支持文本、多模态图片/文件、网页来源卡片、浏览器入口卡片与上下文分隔标记），无须局限在一问一答。
- **按助手隔离的记忆架构（L0–L2 + 原始上下文回表）**（详见 [memory-design.md](./memory-design.md)）：
  - **L0（工作记忆）**：当前 Epoch 的活跃上下文窗口（严格按 `assistant_id` 隔离，80% 同步 Compact）；
  - **L1（Core Memory）**：结构化常驻热记忆章节树，按 `core_memory_rev` 做单向增量 Delta 注入；
  - **L2（Neo4j 5.x 双层时序知识图谱）**：由主助手自主调用 `memory_graph_upsert` / `memory_graph_invalidate` / `memory_record_episode` 写入与维护的 `:Entity` 节点、双时态 `:RELATES_TO` 事实边（`valid_at`/`invalid_at` + PG 锚点）与时间线 `:Episode` 里程碑节点（`:NEXT` / `:MENTIONS`），通过原生 HNSW 多语言向量索引 + 精确/别名/标识符匹配 + 多跳图遍历实现零词典分词检索；
  - **原始上下文与工具输出回表（PostgreSQL `context_items`）**：严格过滤 `reasoning` 与 `system_reminder`，完整保留 `user_message` / `assistant_message` / `function_call` / `function_call_output`，提供基于 Neo4j 锚点的三级渐进式回表（`context_history_fetch` 区间游标分页、`context_item_read` O(1) 主键分段精读、`context_grep` `pg_bigm` 多模式 OR 子串/正则查找）。
- **按需派生轻量 Sub-Agent（Ephemeral Worker）**：对外永远只有主 Assistant 与用户交互；当面临重度调研、长文档阅读或可并行子任务时，主 Assistant 可通过内置 `spawn_subagent` 工具基于 Temporal `ChildWorkflow` 派生一次性隔离上下文的子分身（`maxDepth = 1`、只读/受限工具白名单、禁止写长期记忆与调用 `send_message`），干完活仅将精炼结论与产物路径回传主 Assistant，并支持父取消级联中止。
- **主动唤醒能力**：内置定时日程（`cron` / `once` / `interval`，基于 Temporal Schedules）与每助手多条入站 Webhook（外部系统事件触发助手工作流），支持离屏消息合并（`coalesce_ms`）与移动端离线推送。
- **沙箱工具与代码编排（PTC）**：支持持久化工作区文件操作、无网无盘 JS 沙箱（`sandbox/js_runtime`，gRPC 双向流 + 幂等 `ProgramJournal`）、个人 MCP 服务与 Tavily 联网检索。
- **生产级稳定性与可观测**：PostgreSQL 17 逻辑复制 + Debezium CDC Outbox Event Router → Apache Kafka 零丢数据异步骨干、TCC 微美元预冻结防透支账本、Redis + Lua RPM/TPM 双层限流与多 Provider 熔断降级、双层安全风控（静态 AVC + Fail-Closed LLM Reviewer）、ClickHouse 25.8 遥测/成本/审计分析与 OpenTelemetry 全链路追踪。

### 按需启用特性（默认关闭）
- **浏览器专属沙箱 + Shell 数据处理（E2B / Local Docker + Restic DEK 加密快照）与独立热点转发网关（`browser-gateway`）**：沙箱仅运行最大化 Chromium（无完整桌面环境/窗口管理器），由零外部依赖的 Go 守护进程（`sandbox/daemon`）统一提供浏览器实时画面（`/ws/rfb` + `/ws/control`）、原生 Chromium CDP 浏览器自动化（`/api/browser/*`）、`/workspace` 隔离 Shell 数据处理（`/api/shell/exec`）与文件同步（`/api/files`），并配合无状态零 DB 网关（`backend/browser-gateway`）。云端 E2B 凭据与模板由管理后台 `model_providers`（`category=sandbox, protocol=e2b`）加密管理并跨 `api`/`worker` 热生效（同时支持在后台检测模板存在性并通过 E2B Build System 2.0 触发云端构建）；未启用 E2B 服务商且未开启本地 `local` 调试模式时 `/api/v1/assistants/{id}/browser*` 返回 `501 browser_disabled`、工具目录与调度器自动隐藏浏览器工具；启用后支持 `e2b` 云微虚拟机与 `local` 本地/Docker 两种运行模式。

---

## 2. 平台核心不变量（Platform Invariants）

1. **无状态上游 LLM 调用**：永远通过 HTTP POST SSE 调用 OpenAI Responses API，`store=false`，禁用 `previous_response_id`，不依赖厂商私有 Compact 端点，确保随时可跨模型/跨服务商热切换。
2. **推理密文原样保真**：请求恒带 `include=["reasoning.encrypted_content"]`，同 Epoch 内跨步与跨模型切换均原样回放 `reasoning` 项；仅在 Compact 生成纯文本摘要时跳过不透明密文。
3. **80% 同步自压缩（Compact）**：上下文达到上限的 80%（默认 `272,000 * 0.80 = 217,600`，支持在管理后台按模型窗口动态调整）时同步发起无状态摘要压缩，保留最近约 25% 完整轮次（绝不拆断 `function_call` 与 `function_call_output` 配对），递增 `current_epoch` 并固化 Checkpoint。
4. **多模态 Base64 水合与短效媒体缓存**：L0 上下文与消息仅持久化 `asset_id` / `ephemeral_id` 引用；发起 LLM 请求时经统一 `MediaHydrator` 从 RustFS 或 Redis 短效媒体存储（`EphemeralMediaStore`，用于浏览器实时截图等临时多模态输出）读取并转为原生 Responses API 多模态输入（`input_image` / `input_file` / `input_audio`，严禁向上游传递外链或 S3 URL），并限制历史工具多模态输出的近因水合窗口（默认保留最近 2 条）。
5. **L1 Core Memory 增量 Delta 注入**：新 Epoch 首步注入当前助手的 Baseline，后续步骤仅按 `last_injected_core_rev` 注入 Delta 变更，禁止每步全量 dump，保护 Prompt Cache 命中率。
6. **软步数警告而非硬截断**：默认 `soft_step_warn = 500` 注入策略反思提醒，`500 + hard_step_grace(50) = 550` 步触发 `force_stopped`。
7. **防透支金融级 TCC 计费**：主对话 LLM、联网检索与沙箱调用必经 **Reserve（预冻结）→ Settle（按实耗多退少补）→ Release（异常释放）**；所有余额变动为不可变带符号微美元流水（`delta_usd_micros`），严禁直接覆写余额。
8. **三层安全门控与人工审批兜底**：所有工具执行前必经内存静态 AVC 预检（平台红线直接 `HARD_DENY`，不可申请审批）；命中 `REVIEW_REQUIRED` 或敏感规则时经上下文隔离的 `LlmToolReviewer` 自动审批（Fail-Closed，异常/超时绝不放行）；涉及敏感/不可逆操作（如注销账号、删除数据、外部写操作）被自动审批拒绝放行时，冻结参数哈希（`arguments_sha256`）并在用户聊天气泡内弹出「审批选项卡」（`approval_request`），经 Temporal 零线程挂起等待用户点击允许/拒绝。
9. **单层 Sub-Agent 权限收缩与越界上报**：子分身固定 `depth = 1`（禁止二次派生），绝对禁止 `spawn_subagent`、`send_message` 与长期记忆写入；在主助手派发授权范围内直接走自动审批（高危敏感仍弹用户气泡审批）；超出授权范围的越界请求经 Temporal Signal 上报主助手审批扩权（`ALLOW_SCOPE` / `DENY`），审批通过后仍须通过平台安全门控；所有 Token 与成本统一归因到 `root_run_id`。

---

## 3. 代码分层与模块化依赖拓扑

后端核心采用 Java 21（虚拟线程）+ Spring Boot `4.2.1` + jOOQ `3.21.10` + Jackson 3，严格维护单向无环（DAG）的核心业务模块六边形架构（内核零框架 + 共享 `runtime` Spring 胶水层 + `api`/`worker` 双可执行应用），并外挂 1 个独立的 Go 无状态热点转发网关（`backend/browser-gateway`，零数据库依赖，仅连 Redis 7）：

```text
                       [ common ]  (仅 JDK 21 + slf4j，零业务/框架依赖)
                           ▲
                       [ domain ]
                           ▲
      ┌────────────┬───────┼───────┬────────────┐   [ browser-gateway (Go) ]
      ▼            ▼       ▼       ▼            ▼   (独立无状态 WS 热点网关，
[persistence]  [memory] [audit] [execution]  [agent]  零 PG 依赖，仅连 Redis 7)
      ▲            ▲       ▲       ▲            ▲
      └────────────┴───────┼───────┴────────────┘
                           │
                      [ runtime ]  (共享 Spring Boot 自动配置 / Redis 适配器 / Properties)
                           ▲
               ┌───────────┴───────────┐
               ▼                       ▼
            [ api ]                [ worker ]            ← 两个可执行 Spring Boot 应用

[ migrations ] (纯 Flyway SQL，供 api/worker 启动与 persistence Testcontainers 测试)
```

### 各模块职责边界

| 模块 | 依赖范围 | 职责边界 |
| :--- | :--- | :--- |
| `common` | 仅 JDK + slf4j | `logging`、`pagination`、`crypto`（AES-GCM/路径校验/Token 估算/UUIDv5）、`redis` Key 常量、`kafka` 常量、`event` 信封。**不放 HTTP 错误码与响应体** |
| `migrations` | 无代码 | Flyway SQL 迁移脚本 |
| `domain` | `common` | 按业务子域组织的 `record`、`WireEnum`、`New*` 命令、`*Repository` 与核心 Port（`ToolDispatcher`、`ToolRegistry`、`ToolAvcEvaluator`、`ToolReviewer`、`WorkspaceFileSystem`、`BrowserProvider`、`RealtimeEventPublisher`、`PushNotifier`） |
| `persistence` | `domain` + jOOQ + PG + Jackson 3 | `persistence/jooq`（真实 PG 反向生成，提交入库）+ `Jooq*Repository` 实现 + PostgreSQL Testcontainers 集成测试 |
| `memory` | `domain` + Neo4j Driver + OpenAI SDK | 按 `assistant_id` 隔离的 L1 Core Memory Delta 服务、OpenAI Embedding 缓存客户端与 Neo4j 5.x 双层时序知识图谱实现（`Neo4jMemoryGraphRepository`） |
| `audit` | `domain` + ClickHouse + S3 | 内存读写锁 `PolicyCache`（静态 AVC）+ Redis Pub/Sub 热同步、ClickHouse 批量写入、RustFS Gzip 原始归档 |
| `execution` | `domain` + gRPC + S3 + MCP | **全部工具调度与执行**：`DefaultToolDispatcher`、Schema/AVC/Review 门控、内置 `send_message`、工作区文件工具、L1 `core_memory_*` 与图记忆/上下文回表工具（`memory_graph_*`、`memory_record_episode`、`context_history_fetch`、`context_item_read`、`context_grep`）、`spawn_subagent` 编排工具、PTC `ProgramJournal` + `sandbox/js_runtime` gRPC 双向流、MCP/Tavily、`BrowserDaemonClient` / `E2bBrowserProvider` / `DisabledBrowserProvider` 与 `BrowserTools`（`browser_*` + `sandbox_shell` + `sandbox_sync`） |
| `agent` | `domain` + Resilience4j | **纯认知循环与 LLM 层**：6 步 `AgentLoopEngine`、`ContextAssembler`、`ReminderBuilder`、`ContextCompactor`、LLM Gateway（Responses SSE + 熔断/降级 + RPM/TPM 限流 + TCC 计费装饰器）、`LlmToolReviewer` |
| `runtime` | 能力模块 + Spring Boot + Redis + Caffeine | `api` 与 `worker` 共享的 Spring 胶水与自动装配层：`Yuki*Properties` 强类型配置绑定、jOOQ Repository 与 L1 Caffeine 缓存装饰器、`RedisRpmTpmRateLimiter`、`RedisWsEventPublisher`、`RedisRunCancellationPort`、`RedisBrowserTicketStore`、`RedisBrowserLockPort`、`RedisEphemeralMediaStore`、`PolicyCache` 热同步与对象存储/浏览器控制面工厂 |
| `api` | `runtime` + Spring Web + WebSocket | 独立持有 `error`/`exception`/`web`；认证安全（JWT/MFA/OAuth/Session/WS Ticket）、全部业务 REST API、增量同步接口、**用户级文本事件 WebSocket Hub（`/api/v1/ws`）**、浏览器沙箱控制面（`BrowserControlService`） |
| `worker` | `runtime` + `memory` + Temporal + Kafka | Temporal Workflows（`AssistantLoopWorkflow`、`SubAgentWorkflow`、`ScheduleTriggerWorkflow`）与 Activities、Kafka Consumers（助手事件派发、离线 Push、ClickHouse 遥测）、Neo4j 图记忆装配、TCC 超期冻结对账、浏览器沙箱空闲自动休眠清理器（`IdleBrowserReaper`） |
| `browser-gateway` | Go（`gorilla/websocket` + `go-redis/v9`） | 独立无状态浏览器画面热点转发网关（默认 `:8085`，**零数据库依赖**）：查 Redis Hash 校验短效 Ticket、订阅 `yuki:{env}:browser:evict` 即时踢线、以 32 KiB 池化流式管道向沙箱 `sandbox/daemon` 透传 `/ws/rfb` 二进制帧与 `/ws/control` 控制帧，并暴露 `/healthz` 与 `/metrics` |

### 跨语言侧边执行组件
- `sandbox/js_runtime`（Rust + 官方 `deno_core` / V8，运行于 gVisor `runsc`）：无网无盘隔离 V8 沙箱，支持单次 V8 堆内存上限（`YUKI_JS_RUNTIME_MAX_HEAP_MB`，默认 64 MiB + 近上限回调安全中止）、`v8::IsolateHandle::terminate_execution()` 超时/取消硬中止、并发信号量限流（`YUKI_JS_RUNTIME_MAX_CONCURRENCY`，默认 16），通过 gRPC 双向流 `ExecuteProgram` 与 `execution` 协同完成 `async/await` 与 `Promise.all` 并发 PTC。
- `sandbox/daemon`（Go，运行于 `sandbox/browser` 浏览器专属沙箱内）：监听 `:6080`，提供 `/ws/rfb`（透传最大化 Chromium 的 `Xvnc :5900` 画面）、`/ws/control`（X11 中文 IME 注入与剪贴板同步）、`/api/browser/*`（直连 Chromium CDP `127.0.0.1:9222` 的标签页/导航/交互元素快照与截图/点击输入/页面 JS 求值）、`/api/shell/exec`（`/workspace` 隔离 Shell 数据处理）与 `/api/files`（工作区文件同步）。

---

## 4. 核心运行链路

### 4.1 长期在线助手循环与实时 WebSocket 推送
1. 客户端调用 `POST /api/v1/assistants/{id}/messages`（携带 `client_msg_id` 幂等键）→ `api` 在同一 PG 事务内递增 `assistants.last_seq`、写入 `messages` 与 `context_items`，并对 `outbox_events` 执行 **同事务 `INSERT + DELETE`**（`aggregate_type = 'assistant.dispatch'`，WAL 捕获插入事件且表保持 0 行零膨胀），同时经 Redis Pub/Sub 广播 `message.created` 到用户其他在线设备。
2. Debezium PostgreSQL 连接器（`pgoutput`）毫秒级捕获该事件，经 Outbox `EventRouter` SMT 路由至 Kafka `yuki.assistant.dispatch`（按 `assistant_id` 分区有序）；`worker` 消费并幂等调用 Temporal `SignalWithStart(WorkflowID = assistant-loop:{uid}:{assistantId})`。
3. `AssistantLoopWorkflow` 按助手配置执行短窗消息合并（`coalesce_ms`），推送 `assistant.status = typing` 与 `run.started`，随后循环执行 6 步认知步骤：
   - 助手需要回复用户时，显式调用内置 `send_message` 工具，将结构化气泡消息落库 `messages`、更新未读数并通过 Redis Pub/Sub 推送 `message.created` 到在线设备；若用户离线，经 Outbox → `yuki.push.outbound` 发送移动端推送。
   - 用户发送新消息或取消指令时，通过 Signal 实时进入运行中的工作流（插话注入下一轮系统提醒，或立即终止当前 Run）。
   - 单次 Workflow 执行每 80 步自动 `ContinueAsNew` 防止历史膨胀，空闲 15 分钟自动休眠。
4. 客户端断线重连后通过 `POST /api/v1/auth/ws-ticket` 重建 `/api/v1/ws` 连接，并调用 `GET /api/v1/sync/delta?cursors=aid:seq,...` 追平断线期间全部漏收消息。

### 4.2 轻量 Sub-Agent 派生与分级审批（Temporal Child Workflow + Signal）
- 主 Assistant 在工具执行阶段发出 `spawn_subagent(mode=parallel|sequential, tasks=[...])` 并为每个子任务签发最小权限范围；
- `AssistantLoopWorkflow` 识别待派发子任务，通过 Temporal `ChildWorkflow`（`SubAgentWorkflow`）执行并行扇出与 `Promise.allOf` 扇入汇聚；
- 每个子分身运行在临时隔离上下文中（仅携带精简 Task Brief + 授权范围，硬禁止 `spawn_subagent`、`send_message` 与长期记忆写入，`depth = 1` 禁止二次派生）；
- **分级审批**：
  - 授权范围内工具调用直接走统一安全门控（`静态 AVC → LlmToolReviewer 自动审批 → 高危敏感被拒则弹用户气泡审批`），不额外唤醒主助手；
  - 超出初始授权范围的越界调用，由 `SubAgentWorkflow` 挂起并向主 `AssistantLoopWorkflow` 发送权限审批 Signal，由主助手决策 `ALLOW_ONCE` / `ALLOW_SCOPE` / `DENY`；
  - 任何需要人类确认的敏感操作（无论主助手还是子分身触发），均冻结 `arguments_sha256` 落库 `tool_approvals`、在聊天时间线插入 `approval_request` 气泡选项卡并挂起 Temporal Workflow，等待用户点击允许/拒绝（或超时自动 Fail-Closed 拒绝）；
- 主 Assistant 取消时 Temporal 自动级联取消全部运行中的子分身；子分身产生的 Token 消耗与遥测 Span 统一通过 `root_run_id` 归因。

### 4.3 沙箱工作区与浏览器热点网关解耦

生产 Compose 的 `api` 与 `worker` 通过 `YUKI_BROWSER_LOCAL_DAEMON_BASE_URL`、`YUKI_BROWSER_LOCAL_TRAFFIC_TOKEN`、`YUKI_BROWSER_LOCAL_VNC_PASSWORD` 接收 local 模式配置。启用 local 模式时需配置容器可访问的 daemon 地址、非空流量令牌与自定义 VNC 密码，供启动校验及沙箱连接使用。

- **持久化工作区与 PTC**：每个助手拥有独立的持久化工作区（PG `workspace_nodes` + RustFS 对象存储 + ETag 乐观锁）与 PTC JS 沙箱，零冷启动提供文件读写与代码编排能力。
- **浏览器专属沙箱、Shell 数据处理与独立热点网关（按需开启）**：
  - **控制面与工具层**位于 `execution` + `api` + `worker`：负责 E2B（或本地/Docker `local` 模式按助手隔离工作区）浏览器沙箱启停、每助手 Redis 生命周期锁与接管锁、每沙箱 AES-256 DEK 封装与 Restic 加密快照（备份前有序停止 Chromium 并清理锁文件以确保 `/home/user/.chrome-profile` 与 Cookie 一致）、与工作区双向增量同步、空闲超时自动休眠与 `sandbox_seconds` 计费；Agent 通过 `BrowserDaemonClient` 统一调用 CDP 浏览器控制工具（`browser_open` / `browser_navigate` / `browser_snapshot` / `browser_act` / `browser_eval` / `browser_request_takeover`）及数据处理 Shell（`sandbox_shell` / `sandbox_sync`）。当遇到人机验证、登录或 2FA 等需人工介入场景时，由 Agent 主动调用 `browser_request_takeover` 落库 `browser_takeovers`、向聊天时间线发送 `browser_takeover` 交互卡片并复用 Temporal 挂起等待用户在实时浏览器画面完成操作后恢复继续执行；并在 Redis Hash `yuki:{env}:browser:ticket:{token}` 签发短效 `BrowserViewer` 票据、通过 `yuki:{env}:browser:evict` 广播踢线。
  - **数据面（热点接口）**独立部署无状态 **`browser-gateway`**（零 PG 依赖，只连 Redis 验 Ticket、校验 WebSocket Origin 与单助手并发连接上限，并透传 `/ws/rfb` 与 `/ws/control` 到 `sandbox/daemon :6080`），实现高带宽浏览器实时画面流与业务 `api` 的物理隔离。

---

## 5. 基础设施拓扑

```text
[ frontend/app (Expo RN + Native VNC) ]  &  [ frontend/web & frontend/desktop (Tauri v2) ]
        │ HTTPS REST + WSS /api/v1/ws              │ WSS RFB/Control
        ▼                                          ▼
   [ yuki-api ]                            [ browser-gateway (独立无状态) ]
        │                                          │
        ├──► PostgreSQL 17 (OLTP + logical WAL + TCC + context_items pg_bigm 零分词回表) └──► Browser Sandbox sandbox/daemon (:6080: RFB + CDP + Shell)
        │       └──► Debezium Connect (Outbox EventRouter + Heartbeat)
        │               └──► Apache Kafka KRaft (assistant.dispatch / push.outbound)
        ├──► Redis 7 (WS Ticket & Pub/Sub / 限流 / 策略热同步 / Embedding 缓存 / 浏览器 Ticket)
        ├──► RustFS (工作区文件 / 媒体资产 / 原始冷归档)
        │
   [ yuki-worker ]
        ├──► Temporal (AssistantLoop + SubAgent + Schedules)
        ├──► Neo4j 5.x (分助手双层时序知识图谱 Entity + RELATES_TO + Episode + HNSW 向量索引)
        ├──► Kafka Consumers & Telemetry Producer
        │       ├──► Temporal SignalWithStart (assistant.dispatch)
        │       ├──► ClickHouse 25.8 (telemetry.raw 直发 → 成本物化视图 + 审计检索)
        │       └──► Mobile Push Outbound (push.outbound)
        └──► gRPC 双向流 ──► sandbox/js_runtime (Rust Deno/V8 on gVisor)
```
