# Yuki 事件契约（Kafka / HTTP SSE / Redis）

本文档统一规定系统内的所有异步消息信封、Kafka Topic、客户端 SSE 事件流格式以及 Redis 键空间约定。所有常量均集中定义在 `common` 模块（`KafkaTopics`、`RedisKeys`、`EventEnvelope`、`EventType`）。

---

## 1. 统一事件信封（`EventEnvelope`）

所有进入 Kafka 与 SSE 的事件均携带统一元数据，支持幂等消费、全链路追踪与 Schema 演进：

```json
{
  "event_id": "0194f3a1-...",
  "schema_version": 1,
  "event_type": "telemetry.llm_span",
  "occurred_at": "2026-12-14T12:00:00.123Z",
  "trace_id": "4bf92f3577b34da6a3ce929d0e0e4736",
  "user_id": "0194f000-...",
  "payload": {}
}
```

- **幂等性**：所有 Kafka Consumer 必须基于 `event_id` 保证幂等（ClickHouse 依靠 `ReplacingMergeTree` + `span_id`/`event_id` 去重，ES 依靠确定性文档 ID `PUT _doc/{id}` 幂等，外部渠道推送依靠 Redis/DB `event_id` 去重）。
- **追踪透传**：生产者将 W3C `traceparent` 写入 Kafka Headers 与 `EventEnvelope.trace_id`，消费者恢复 Span Context。

---

## 2. Kafka Topics 契约

- **绝不能丢的业务链路**（对话派发、记忆索引、外部渠道推送）：通过 PostgreSQL 同事务 `INSERT + DELETE` 写入 `outbox_events`，由 **Debezium Outbox Event Router（`infra/debezium/outbox-connector.json`）** 从 WAL 推送至对应 Topic；`traceparent`、`id`、`x-yuki-user-id`、`x-yuki-schema-version` 自动写入 Kafka Headers。
- **高频可观测链路**（遥测与审计）：应用层直发 Kafka，不写 PG Outbox。

| Topic 名称 | Partition Key | 生产者 | 消费者组 | 用途与重试/死信策略 |
| :--- | :--- | :--- | :--- | :--- |
| `yuki.conversation.dispatch` | `conversation_id` | Debezium CDC（`aggregate_type = conversation.dispatch`） | `yuki-conversation-dispatcher` | 用户消息可靠唤醒 Temporal `ConversationLoopWorkflow`（`SignalWithStart`）；同会话分区严格有序，消费幂等去重，失败进 `yuki.conversation.dispatch.dlq` |
| `yuki.memory.index` | `user_id` | Debezium CDC（`aggregate_type = memory.index`） | `yuki-memory-indexer` | L2 Episodic 与 L3 Summary/Context 写入与删除事件；消费端限速调 Embedding API 后 Bulk 写 ES；失败退避重试后入 `yuki.memory.index.dlq` |
| `yuki.channel.outbound` | `user_id` | Debezium CDC（`aggregate_type = channel.outbound`） | `yuki-channel-sender` | Telegram / Discord 外部推送；消费端按渠道限速并识别 HTTP 429 `Retry-After`，超限入 `yuki.channel.outbound.dlq` |
| `yuki.telemetry.raw` | `user_id` | `agent` / `execution` / `audit`（直发） | `yuki-clickhouse-sink` | LLM Span、Tool Call、安全审计高频流；消费端微批攒批（每 200 条或 1s）写 ClickHouse；失败退避重试 5 次后入 `yuki.telemetry.raw.dlq` |

---

## 3. 客户端 HTTP SSE 契约（POST + SSE）

客户端采用两条标准 HTTP SSE 流（基于 HTTP/2 复用连接），支持标准 `Last-Event-ID` 断点续传。

### 3.1 对话运行流：`GET /api/v1/conversations/{conversationId}/runs/{runId}/stream`
底层由 `worker` 写入短期 Redis Stream（`yuki:stream:run:{runId}`，TTL 10 分钟），`api` 读取并转成 SSE 帧，`id:` 即 Redis Stream ID。

| `event:` 类型 | 核心 `data` 字段 | 说明 |
| :--- | :--- | :--- |
| `run.started` | `root_run_id`, `run_id`, `conversation_id`, `trigger_type` | 主运行启动 |
| `run.step.started` | `root_run_id`, `run_id`, `parent_run_id`, `agent_role`, `step_no` | 单步迭代开始 |
| `run.compacted` | `run_id`, `old_epoch`, `new_epoch`, `summarized_items`, `retained_items` | 触发 80% 同步自压缩 |
| `run.reasoning.delta` | `root_run_id`, `run_id`, `agent_role`, `delta` | 推理过程摘要增量（前端可折叠） |
| `run.message.delta` | `root_run_id`, `run_id`, `agent_role`, `delta` | 正文 Markdown 增量（逐字上屏） |
| `run.tool.started` | `root_run_id`, `run_id`, `agent_role`, `tool_call_id`, `parent_tool_call_id`, `tool_name`, `arguments_preview` | 工具调用开始（渲染 `调用工具 xxx >`） |
| `run.tool.reviewed` | `root_run_id`, `run_id`, `tool_call_id`, `tool_name`, `decision`, `reason` | AVC 或 Review Agent 审核结论 |
| `run.tool.finished` | `root_run_id`, `run_id`, `tool_call_id`, `tool_name`, `status`, `duration_ms`, `result_preview` | 工具调用完成 |
| `subagent.started` | `root_run_id`, `parent_run_id`, `run_id`, `agent_role`, `goal` | 多 Agent 子任务启动 |
| `subagent.completed` | `root_run_id`, `parent_run_id`, `run_id`, `agent_role`, `status`, `summary`, `output_files` | 子任务完成或失败 |
| `run.message.completed` | `run_id`, `message_id`, `seq`, `parts` | 整条结构化助手消息落库完成 |
| `run.completed` | `run_id`, `status (completed/failed/cancelled/force_stopped/insufficient_credits)`, `usage`, `error` | 运行终态，服务端随后关闭 SSE |

### 3.2 用户全局通知流：`GET /api/v1/events/stream`
底层对应 Redis Stream `yuki:stream:user:{userId}`（TTL 5 分钟），用于跨 Tab 状态同步：

| `event:` 类型 | 核心 `data` 字段 | 说明 |
| :--- | :--- | :--- |
| `workspace.tree.changed` | `changes: [{ path, parent_path, node_type, action (created/updated/deleted/moved), etag }]` | Agent 或其他 Tab 修改了工作区文件，前端增量刷新左侧树与打开的文件 Tab |
| `conversation.updated` | `conversation_id`, `title`, `folder_id`, `last_seq`, `running` | 会话标题自动生成、归档或运行态变化 |
| `schedule.triggered` | `schedule_id`, `name`, `conversation_id`, `run_id` | 定时日程已触发运行 |
| `credit.updated` | `balance_micros`, `reserved_micros` | 余额或冻结额度更新 |

---

## 4. Redis 键空间与广播约定（`RedisKeys`）

| 类型 | Key / Channel 模板 | TTL | 用途 |
| :--- | :--- | :--- | :--- |
| Stream | `yuki:stream:run:{runId}` | 10m | 单次 Run 的流式增量缓冲（支持 `Last-Event-ID` 断线续传，MAXLEN ~2000） |
| Stream | `yuki:stream:user:{userId}` | 5m | 用户级全局通知缓冲（MAXLEN ~500） |
| Pub/Sub | `yuki:wakeup:run` | — | 所有 `api` 节点仅维护 1 条轻量订阅，收到 `runId` 唤醒内存里等待该 Run 的 `SseEmitter` |
| Pub/Sub | `yuki:wakeup:user` | — | 唤醒内存里等待该 `userId` 全局流的 `SseEmitter` |
| Pub/Sub | `yuki:policy:risk` | — | 广播新版本风控策略，触发全集群 `PolicyCache` 热更新（版本号单调递增防乱序） |
| Pub/Sub | `yuki:cache:invalidate` | — | 广播模型路由、定价、Agent Profile 变更，清理各节点 Caffeine 本地缓存 |
| String/Lua | `yuki:rl:rpm:{scope}:{id}` / `yuki:rl:tpm:{scope}:{id}` | 60s | RPM + TPM 双层分布式限流滑动窗口/令牌桶 |
| String | `yuki:embed:cache:{sha256}` | 24h | Embedding 向量缓存，避免重复计费 |
| Hash | `yuki:desktop:ticket:{token}` | 10m | （Phase 8 云桌面）短效查看票据，存 `userId`, `externalId`, `trafficToken`, `vncPassword`，供独立 `desktop-gateway` 零 DB 校验 |
| Pub/Sub | `yuki:desktop:evict` | — | （Phase 8 云桌面）沙箱 Pause/风控禁用时通知 `desktop-gateway` 立即踢断对应连接 |
