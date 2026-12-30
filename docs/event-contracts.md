# Yuki 事件契约（Kafka / WebSocket / Redis）

本文档统一规定系统内的异步事件信封、Kafka Topic、客户端实时 WebSocket 协议以及 Redis 键空间约定。所有常量均集中定义在 `common` 模块（`KafkaTopics`、`RedisKeys`、`EventEnvelope`、`EventType`）。

---

## 1. 统一异步事件信封（`EventEnvelope`）

进入 Kafka 的事件携带统一元数据，支持幂等消费、全链路追踪与 Schema 演进：

```json
{
  "eventId": "0194f3a1-...",
  "eventType": "assistant.message.created",
  "schemaVersion": 1,
  "occurredAt": "2026-12-15T10:00:00.123Z",
  "producer": "api",
  "userId": "0194f000-...",
  "traceId": "4bf92f3577b34da6a3ce929d0e0e4736",
  "payload": {}
}
```

- **幂等性**：消费端基于 `eventId` 保证幂等（Redis `SETNX` 去重 / ClickHouse `ReplacingMergeTree`）；消费失败路由至 DLQ 时立即释放去重键，避免重放被吞。
- **追踪透传**：`traceparent` 写入 Kafka Headers 与 `EventEnvelope.traceId`，消费者恢复 Span Context。

---

## 2. Kafka Topics 契约

- **绝不能丢的业务链路**（助手调度、离线推送）：经 PostgreSQL 同事务 `INSERT + DELETE` 写入 `outbox_events`，由 **Debezium Outbox Event Router（`infra/debezium/outbox-connector.json`）** 从 WAL 推送至对应 Topic。
- **高频可观测链路**（遥测与审计）：应用层直发 Kafka，不写 PG Outbox。

| Topic 名称 | Partition Key | 生产者 | 消费者组 | 用途与重试/死信策略 |
| :--- | :--- | :--- | :--- | :--- |
| `yuki.assistant.dispatch` | `assistant_id` | Debezium CDC（`aggregate_type = assistant.dispatch`） | `yuki-assistant-dispatcher` | 用户消息、入站 Webhook、定时日程同步（`assistant.schedule.sync` → Temporal Native Schedules）、定时触发、审批决议、运行中上下文引导打断（`assistant.steering.injected`）、运行取消可靠路由至 Temporal（`SignalWithStart` / `Signal`）；同助手分区严格有序，失败进 `yuki.assistant.dispatch.dlq` |
| `yuki.push.outbound` | `user_id` | Debezium CDC（`aggregate_type = push.outbound`） | `yuki-push-sender` | 离线移动端 Push Notification（Expo Push / APNs / FCM）；消费端限速与频控，失败入 `yuki.push.outbound.dlq` |
| `yuki.telemetry.raw` | `user_id` | `agent` / `execution` / `audit`（直发） | `yuki-clickhouse-sink` | LLM Span、Tool Call、安全审计高频流；消费端微批攒批（200 条或 1s）写 ClickHouse；失败重试后入 `yuki.telemetry.raw.dlq` |

Worker 消费者在业务处理成功或收到 Kafka 对死信写入的确认后，才允许提交源消息的消费进度。死信写入失败时持续重试源消息，恢复后继续处理，因此 Kafka 故障期间相关分区会暂停推进。遥测批次从解析到同步落库或死信确认共用刷新锁，确保定时刷新与消费线程共享同一持久化边界。

---

## 3. 客户端实时 WebSocket 契约（`/api/v1/ws`）

客户端先调用 `POST /api/v1/auth/ws-ticket` 获取短效一次性票据（存入 Redis），再建立长连接：

```text
WSS /api/v1/ws?ticket=<one_time_ticket>
```

所有帧使用统一 JSON 信封 `WSEnvelope`：

```json
{
  "id": "evt_...",
  "type": "message.created",
  "ts": "2026-12-15T10:00:00.123Z",
  "assistantId": "uuid",
  "data": {}
}
```

### 3.1 客户端上行帧（Client → Server）

| `type` | `data` 字段 | 说明 |
| :--- | :--- | :--- |
| `ping` | `{}` | 25s 应用层心跳保活（服务端立即回 `pong`） |
| `ack_read` | `assistantId`, `lastReadSeq` | 标记当前查看助手已读游标，多端同步未读数 |

### 3.2 服务端下行帧（Server → Client）

| `type` | 核心 `data` 字段 | 说明 |
| :--- | :--- | :--- |
| `pong` | `{}` | 心跳响应 |
| `message.created` | 完整 `Message` 对象（含 `id`, `seq`, `clientMsgId`, `role`, `senderType`, `contentText`, `parts`, `replyToSeq`, `createdAt`） | 用户发消息多端回显，或助手调用 `send_message` 工具发送的新气泡消息 |
| `assistant.status` | `status`（`idle` / `typing` / `running_tool` / `compacting`） | 助手实时状态指示 |
| `assistant.unread_updated` | `unreadCount`, `lastReadSeq` | 某设备已读后同步给该用户其他在线设备 |
| `assistant.deleted` | `{}` | 助手被删除时通知各端移除本地缓存 |
| `run.started` | `runId`, `triggerType` | 主运行启动 |
| `run.tool.started` | `runId`, `toolCallId`, `toolName` | 工具调用开始 |
| `run.tool.finished` | `runId`, `toolCallId`, `toolName`, `status`, `durationMs` | 工具调用结束 |
| `subagent.started` | `rootRunId`, `runId`, `taskSummary` | 临时 Sub-Agent 子分身启动 |
| `subagent.permission_requested` | `rootRunId`, `runId`, `toolName`, `reason` | 子分身越界请求主助手审批 |
| `subagent.completed` | `rootRunId`, `runId`, `status`, `summary` | 临时 Sub-Agent 子分身完成 |
| `approval.requested` | `approvalId`, `runId`, `toolName`, `riskLevel`, `userSummary`, `reason`, `expiresAt` | 自动审批拒绝敏感操作后发起用户气泡审批 |
| `approval.resolved` | 完整 `ToolApprovalView`（含 `id`, `assistantId`, `status`, `decidedAt`, `decidedNote`） | 用户允许/拒绝或超时后多端同步关闭气泡按钮 |
| `browser.takeover_changed` | `takeoverId`, `assistantId`, `initiatedBy`, `status`, `reason`, `note` | 浏览器人工接管发起、交还或取消后的多端状态同步 |
| `run.completed` | `runId`, `usage` | 运行正常完成 |
| `run.failed` | `runId`, `code`, `error` | 运行异常终止（含余额不足等） |
| `run.cancelled` | `runId` | 用户主动取消完成 |
| `run.force_stopped` | `runId`, `reason` | 达到步数硬上限强制结束 |

断线重连后，客户端自动调用 `GET /api/v1/sync/delta?cursors={assistantId}:{lastSeq},...` 补齐离线期间遗漏的全部 `messages`，确保最终一致、零丢消息。

---

## 4. Redis 键空间与广播约定（`RedisKeys`）

| 类型 | Key / Channel 模板 | TTL | 用途 |
| :--- | :--- | :--- | :--- |
| String | `yuki:{env}:ws:ticket:{ticket}` | 60s | 一次性 WebSocket 握手票据（存 `userId`，消费即删） |
| Pub/Sub | `yuki:{env}:ws:user:{userId}` | — | `worker` / `api` 向该用户全部在线 WebSocket 连接跨节点广播 `WSEnvelope` |
| String | `yuki:{env}:cancel:run:{runId}` | 30m | 运行取消快通道标记，秒级中断活动中的 LLM 流式步骤 |
| String | `yuki:{env}:dedup:dispatch:{eventId}` | 24h | `assistant.dispatch` 消费幂等去重锁（失败入 DLQ 前释放） |
| String | `yuki:{env}:dedup:push:{eventId}` | 24h | `push.outbound` 消费幂等去重锁（与 `dispatch` 隔离，失败入 DLQ 前释放） |
| Pub/Sub | `yuki:{env}:policy:risk` | — | 广播新版本风控策略，触发全集群 `PolicyCache` 热更新 |
| Pub/Sub | `yuki:{env}:cache:invalidate` | — | 广播模型路由、定价变更，清理各节点 Caffeine 本地缓存 |
| String/Lua | `yuki:{env}:rl:rpm:{scope}:{id}` / `yuki:{env}:rl:tpm:{scope}:{id}` | 60s | RPM + TPM 双层分布式限流（预扣 + 实耗回调修正） |
| String | `yuki:{env}:embed:cache:{sha256}` | 24h | Embedding 向量缓存，避免重复计费 |
| Hash | `yuki:{env}:browser:ticket:{token}` | 10m | （浏览器沙箱）短效查看票据，供独立 `browser-gateway` 零 DB 校验 |
| Pub/Sub | `yuki:{env}:browser:evict` | — | （浏览器沙箱）沙箱 Pause/销毁时通知 `browser-gateway` 立即踢断连接 |
| String | `yuki:{env}:browser:lock:{assistantId}` | 90s | （浏览器沙箱）启停生命周期分布式锁，防止并发创建重复沙箱 |
| String | `yuki:{env}:browser:takeover_lock:{assistantId}` | 10m | （浏览器沙箱）人工接管期间锁定 Agent 浏览器写操作，防止抢焦点 |
| String | `yuki:{env}:inspect:media:{userId}:{mediaId}` | 20m | 通用短期多模态检视媒体缓存（浏览器截图、工作区图片/PDF/音频，自动过期不落盘） |
