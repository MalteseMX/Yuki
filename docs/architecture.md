# Yuki 系统架构与模块边界

## 1. 产品定位与范围

Yuki 是一个可自部署、长期在线的个人 AI Workspace 后端与 Web 工作台：

- **ChatGPT 式多会话对话驱动**：支持文件夹归类、多 Tab 并发对话、流式正文/推理输出、内联工具调用折叠、随时插话（Mid-loop Steering）与即时取消。
- **用户全局长期记忆（L0–L3）**：彻底取消分助手记忆隔离；L0 归属单会话，L1（热记忆）/ L2（情景记忆）/ L3（跨会话历史摘要与明细）全局按 `user_id` 共享，配合 Elasticsearch（BM25 + kNN）与 RRF 混合检索。
- **多 Agent 编排**：基于 Temporal `ChildWorkflow` 的主从编排（Lead Agent + Specialist Sub-Agents），支持并行扇出/扇入、独立上下文隔离、级联取消与前端树状进度可视化。
- **持久化工作区文件树**：每个用户拥有独立的工作区目录树（如 `AGENTS.md`、`MEMORY.md`、`weekly-plan.md`、`skills/` 等），Web 左侧栏毫秒级浏览、主区多 Tab 预览编辑，Agent 写文件实时热刷新。
- **外部渠道触达**：`send_message` 工具专职向用户绑定的 Telegram / Discord 推送通知、日程简报与工作区产物。
- **生产级稳定性与可观测**：PostgreSQL WAL + Debezium CDC Outbox Event Router → Kafka 零丢数据异步解耦、TCC 预扣计费账本、RPM/TPM 双层限流与多 Provider 熔断降级、双层风控（静态 AVC + 动态 Review Agent）、ClickHouse 冷热分层分析与 OpenTelemetry 全链路追踪。

### 当前非范围（Phase 0–7 暂不实现，但保留接口与数据位）
- **云桌面执行（E2B + Restic + Xray）与独立热点转发网关（`desktop-gateway`）**：在 Phase 0–7 仅保留 `domain/desktop` 契约、`execution` 中的 `DisabledDesktopProvider` 占位以及 `desktop_sandboxes` 表结构，待 Phase 8 启用。

---

## 2. 平台核心不变量（Platform Invariants）

1. **无状态上游 LLM 调用**：永远使用 HTTP POST SSE 调用 OpenAI Responses API，`store=false`，禁用 `previous_response_id`，不依赖厂商私有 Compact 端点，保证随时可跨模型/跨服务商切换。
2. **推理密文原样保真**：请求恒带 `include=["reasoning.encrypted_content"]`，同 Epoch 内即使切换模型也原样回放 `reasoning` 项；仅在 Compact 生成纯文本摘要时跳过不透明密文。
3. **80% 同步自压缩（Compact）**：上下文达到上限的 80%（默认 `1,000,000 * 0.80 = 800,000`）时，同步发起无状态摘要压缩，保留最近约 25% 完整轮次（绝不拆断 `function_call` 与 `function_call_output` 配对），递增 `epoch` 并固化 Checkpoint。
4. **多模态 Base64 水合**：上下文仅持久化 `asset_id` 引用；发起 LLM 请求时强制从 RustFS 转为 `data:image/...;base64,...`，绝不向上游传外链或 S3 URL。
5. **L1 Core Memory 增量 Delta 注入**：新会话首步注入全局 Baseline，同会话后续步骤仅按 `last_injected_core_rev` 注入 Delta 变更，禁止每步全量 dump，保护 Prompt Cache 命中率。
6. **软步数警告而非硬截断**：不设 10/20 步死上限，默认 500 步注入策略反思警告，550 步触发 `force_stopped`。
7. **防透支金融级计费**：主对话 LLM 调用必须经过 **Reserve（预冻结）→ Settle（实结）→ Release（回滚）**；所有余额变动均为不可变带符号微美元流水（`usd_micros`），严禁提供直接 `setBalance` 接口。
8. **Fail-Closed 安全门控**：所有工具执行前必经静态 AVC 预检；命中高危或策略升级时经 LLM Review Agent 审核，解析失败或调用异常一律拒绝。

---

## 3. 代码分层与 10 模块依赖拓扑

参考 `HyperLLM` 的严格六边形架构，所有内部模块依赖关系必须保持单向无环（DAG）：

```text
                       [ common ]  (仅 JDK 21 + slf4j，零业务/框架依赖)
                           ▲
                       [ domain ]  (仅依赖 common：纯模型、值对象、Repository & Port 接口)
                           ▲
      ┌────────────┬───────┼───────┬────────────┐
      ▼            ▼       ▼       ▼            ▼
[persistence]  [memory] [audit] [execution]  [agent]    ← 五大平级库，禁止互相直接依赖
      ▲            ▲       ▲       ▲            ▲
      └────────────┴───────┼───────┴────────────┘
                           │
               ┌───────────┴───────────┐
               ▼                       ▼
            [ api ]                [ worker ]            ← 两个可执行 Spring Boot 应用

[ migrations ] (纯 Flyway SQL，供 api/worker 启动与 persistence Testcontainers 测试)
```

### 各模块职责边界

| 模块 | 依赖范围 | 职责边界 |
| :--- | :--- | :--- |
| `common` | 仅 JDK + slf4j | `logging`、`pagination`、`crypto`（AES-GCM/路径校验/Token 估算）、`redis` Key 常量、`kafka` 常量、`event` 信封。**不放 HTTP 错误码与响应体** |
| `migrations` | 无代码 | Flyway SQL 迁移脚本（`V1__init.sql` 起） |
| `domain` | `common` | 按业务子域组织的 `record`、`WireEnum`、`New*` 命令、`*Repository` 与核心 Port（`ToolDispatcher`、`ToolRegistry`、`ToolAvcEvaluator`、`ToolReviewer`、`WorkspaceFileSystem`、`ChannelAdapter`、`DesktopProvider`） |
| `persistence` | `domain` + jOOQ + PG + Jackson 3 | `persistence/jooq`（真实 PG 反向生成，提交入库）+ `Jooq*Repository` 实现 + PostgreSQL Testcontainers 集成测试 |
| `memory` | `domain` + ES 8 客户端 | 全局 L1 Core Memory、L2 Episodic、L3 跨会话摘要 Worker、ES BM25 + kNN + RRF 融合检索与 PG 降级 |
| `audit` | `domain` + ClickHouse + S3 | 内存读写锁 `PolicyCache`（静态 AVC）+ Redis 热同步、ClickHouse 批量写入、RustFS Gzip 原始归档 |
| `execution` | `domain` + gRPC + S3 + MCP | **全部工具调度与执行**：`DefaultToolDispatcher`、JSON Schema/AVC/Review 门控、PTC `ProgramJournal`、`sandbox/js_runtime` gRPC 双向流、`ManagedWorkspaceFileSystem` + 工作区工具、Telegram/Discord 渠道适配器、`delegate_tasks`、`memory_search` 代理、MCP/Tavily、`DisabledDesktopProvider` |
| `agent` | `domain` + Resilience4j + Redis | **纯认知循环与 LLM 层**：6 步 `AgentLoopEngine`、`ContextAssembler`、`ReminderBuilder`、`ContextCompactor`、LLM Gateway（Responses SSE + 熔断/降级 + RPM/TPM 限流 + TCC 计费装饰器）、`LlmToolReviewer`、`MemoryCurator` |
| `api` | 聚合模块 + Spring Web | 独立持有 `error`/`response`/`exception`/`web`；JWT 鉴权、全部业务 REST 接口、**POST + HTTP SSE** 流式推流（Redis Stream + `Last-Event-ID`） |
| `worker` | 聚合模块 + Temporal + Kafka | Temporal Workflows/Activities、Kafka Consumers（对话派发 Signal Temporal、全局记忆索引、ClickHouse 遥测、TG/Discord 推送）、TCC 超期冻结对账 |

### 跨语言侧边执行组件
- `sandbox/js_runtime`（Rust + Deno/V8，运行于 gVisor `runsc`）：无网无盘隔离 JS 沙箱，通过 gRPC 双向流 `ExecuteProgram` 与 `execution` 协同完成 PTC。
- `sandbox/daemon`（Go，未来运行于 E2B 云桌面内）：监听 `:6080`，提供 `/ws/rfb`（透传 `Xvnc :5900`）与 `/ws/control`（X11 中文 IME 注入与剪贴板同步）。

---

## 4. 核心运行链路

### 4.1 对话主循环与 POST + SSE 推流
1. 前端 `POST /api/v1/conversations/{id}/messages` → `api` 在同一 PG 事务内写入 `messages`，并对 `outbox_events` 执行 **同事务 `INSERT + DELETE`**（`aggregate_type = 'conversation.dispatch'`，WAL 捕获插入事件且表保持 0 行零膨胀），返回 `message_id` / `run_id`。
2. Debezium PostgreSQL 连接器（`pgoutput` 逻辑复制）从 WAL 毫秒级捕获该事件，经 Outbox `EventRouter` SMT 路由至 Kafka `yuki.conversation.dispatch`（按 `conversation_id` 分区有序）；`worker` 消费后幂等调用 Temporal `SignalWithStart(WorkflowID = conversation-loop:{uid}:{convId})`。
3. `ConversationLoopWorkflow` 执行 6 步循环；Step 4/5 产生的流式增量（`reasoning.delta`、`message.delta`、`tool.*`、`subagent.*`）实时写入短期 **Redis Stream** 并向节点级 Redis Pub/Sub 通道发唤醒信号。
4. 前端通过 `GET /api/v1/conversations/{id}/runs/{runId}/stream`（HTTP SSE）消费事件；断网重连带 `Last-Event-ID` 从 Redis Stream 断点续读，保证零丢字。
5. 全局事件（如 `workspace.tree.changed`）通过用户级轻量 SSE `GET /api/v1/events/stream` 推送，基于 HTTP/2 与对话流共享连接。

### 4.2 多 Agent 编排（Temporal Child Workflow）
- 主 Agent 在 Step 5 发出 `delegate_tasks(mode=parallel|sequential, tasks=[...])`；
- `ConversationLoopWorkflow` 识别挂起的委托任务，为每个子任务派生独立的 Temporal `ChildWorkflow`（`SubAgentWorkflow`），配合 `Promise.allOf` 并行扇出/扇入；
- 每个子 Agent 拥有独立的临时上下文窗口、角色 Prompt、工具白名单、模型配置和步数预算，执行结果（摘要 + 产出工作区路径）返回主 Agent；
- 父会话取消时 Temporal 自动级联取消全部运行中的子 Workflow；
- 强制限制编排深度（默认 `maxDepth = 1`，可配置上限 `2`），防止无限递归派生。

### 4.3 工作区文件树与云桌面热点网关解耦
- **当前阶段（Phase 4 起）**：`ManagedWorkspaceFileSystem` 使用 PostgreSQL `workspace_nodes` 存目录元数据、RustFS 存文件内容，提供毫秒级左侧工作树查询与多 Tab 预览编辑，无需任何云桌面运行。
- **未来阶段（Phase 8 云桌面）**：
  - **控制面**留在 `execution` + `api` + `worker`：负责 E2B 启停、Restic DEK 加密备份、与 `ManagedWorkspaceFileSystem` 双向同步，并在 Redis 签发短效 `ViewerTicket`（返回完整 `rfbWsUrl`、`controlWsUrl`、`protocol: RFB_WS | WEBRTC`）。
  - **数据面（热点接口）**独立部署无状态 **`desktop-gateway`**（零 PG 依赖，只连 Redis 验 Ticket 并以 Netty 或 Go 透传 `/ws/rfb` 与 `/ws/control`），实现高带宽二进制画面流与普通业务 `api` 的物理隔离。

---

## 5. 基础设施拓扑

```text
[ frontend/web (Vite + React + shadcn/ui) ]
       │ HTTP POST + SSE (HTTP/2)                  │ (Phase 8) WSS RFB/Control
       ▼                                           ▼
  [ yuki-api ]                             [ desktop-gateway (未来独立) ]
       │                                           │
       ├──► PostgreSQL 17 (OLTP + logical WAL + TCC) └──► E2B sandbox/daemon (:6080)
       │       └──► Debezium Connect (Outbox EventRouter + Heartbeat)
       │               └──► Apache Kafka KRaft (conversation.dispatch / memory.index / channel.outbound)
       ├──► Redis 7 (SSE Stream / 限流 / 策略 / Ticket)
       ├──► RustFS (工作区文件 / 媒体 / 原始冷归档)
       │
  [ yuki-worker ]
       ├──► Temporal (ConversationLoop + SubAgent + Schedules)
       ├──► Kafka Consumers & Telemetry Producer
       │       ├──► Temporal SignalWithStart (conversation.dispatch)
       │       ├──► ClickHouse 25.8 (telemetry.raw 直发 → 成本物化视图 + 审计检索)
       │       ├──► Elasticsearch 8 + IK (memory.index → 全局记忆 BM25 + kNN + RRF)
       │       └──► Telegram / Discord Outbound (channel.outbound)
       └──► gRPC 双向流 ──► sandbox/js_runtime (Rust Deno/V8 on gVisor)
```
