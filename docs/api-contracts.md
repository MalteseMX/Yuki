# Yuki REST 与 WebSocket 接口契约

所有业务接口统一挂载在 `/api/v1` 前缀下，健康检查挂载在 `GET /healthz`（Actuator 探针 `/actuator/health/{liveness,readiness}` 与指标 `/actuator/prometheus` 独立监听管理端口：`api` 默认 `:9080`、`worker` 默认 `:9081`，不与业务端口混用）。

### 序列化与错误约定
- **字段命名**：JSON 请求体、响应体及查询参数统一采用 **`camelCase`**（与 Spring Boot 4 / Jackson 3 默认策略及 TypeScript 习惯一致）；
- **成功响应**：直接返回资源对象，集合列表返回 `{ "items": [...] }`；无内容返回 HTTP `204 No Content`；
- **错误响应**：返回标准 HTTP 状态码（`400`/`401`/`402`/`403`/`404`/`409`/`413`/`429`/`501`/`500`）与统一错误体：
  ```json
  {
    "code": "insufficient_credits",
    "error": "Insufficient available credits"
  }
  ```

---

## 1. 认证、安全与设备（`/api/v1/auth`, `/api/v1/me`, `/api/v1/devices`）

### 已实现接口
- `GET /api/v1/auth/config` — 公开读取注册与找回安全策略 `{ registrationEnabled, turnstileEnabled, turnstileSiteKey, emailVerificationRequired, passwordResetEnabled }`（供 Web / Desktop / App 动态渲染注册防刷、邮箱验证与忘记密码入口）
- `POST /api/v1/auth/register/email-code` — 发送注册 6 位数字邮箱验证码（`{ email, turnstileToken? }`；60 秒冷却、单 IP 15 次/小时、单邮箱 5 次/小时，若同时开启 Turnstile 则在发信前强制校验人机令牌以防 SMTP 邮件轰炸），返回 `{ cooldownSeconds, expiresInSeconds }`
- `POST /api/v1/auth/password/forgot` — 申请密码重置 6 位邮箱验证码（`{ email, turnstileToken? }`；防邮箱枚举统一响应、60 秒冷却与小时限流，若开启 Turnstile 则在发信前强制校验 `action=password_reset`），返回 `{ cooldownSeconds, expiresInSeconds }`
- `POST /api/v1/auth/password/reset` — 使用 6 位邮箱验证码重置密码（`{ email, code, newPassword }`；原子消费一次性验证码、更新密码哈希并吊销全部既有设备会话），返回 `204 No Content`
- `POST /api/v1/auth/register` — 邮箱 + 用户名注册（含 `displayName`, `deviceId`, `deviceName`, `platform`, `timezone`, 可选 `turnstileToken`, 可选 `emailVerificationCode`，密码至少 8 位；支持管理后台热开关公开注册、Cloudflare Turnstile 人机校验、一次性临时邮箱拦截、单 IP 分/时/天 + 网段 + 邮箱别名归一化限流及注册 6 位邮箱验证码单次校验并自动标记 `emailVerifiedAt`），返回 `AuthTokens`（含 `accessToken`, `refreshToken`, `expiresAt`, `user`, `localDbKey`）
- `POST /api/v1/auth/login` — 邮箱或用户名登录（`identifier`, `password`, 设备信息；按 IP 与账号维度防爆破限流），返回 `AuthTokens`
- `POST /api/v1/auth/refresh` — 轮换 Refresh Token（`{ refreshToken }`；按 IP 限流）并签发新 `AuthTokens`
- `POST /api/v1/auth/logout` — 吊销当前设备 Session
- `GET /api/v1/auth/oauth/providers` — 查询启用的第三方 OAuth 登录提供方列表（当前默认返回空数组）
- `GET /api/v1/auth/local-key` — 获取端侧加密数据库密钥 `{ localDbKey }`（64 位十六进制）
- `POST /api/v1/auth/ws-ticket` — 签发 60 秒一次性 WebSocket 握手票据 `{ ticket, expiresAt }`
- `GET /api/v1/me` / `PATCH /api/v1/me` / `DELETE /api/v1/me` — 个人信息、偏好设置与注销账号
- `POST /api/v1/me/password` — 修改密码（`currentPassword`, `newPassword`，新密码至少 8 位）
- `GET /api/v1/me/sessions` / `DELETE /api/v1/me/sessions/{id}` / `POST /api/v1/me/sessions/revoke-others` — 多端登录设备管理
- `GET /api/v1/interests` — 获取引导兴趣主题列表
- `PUT /api/v1/devices/{deviceId}/push-token` — 上报或更新移动端 Push Token（`{ pushToken }`）

### 规划中接口（暂未在普通用户侧开放，客户端当前不调用）
- `POST /api/v1/auth/mfa/verify` — 用户侧两步验证登录校验
- `POST /api/v1/auth/email/resend` / `POST /api/v1/auth/email/verify` — 已登录用户的邮箱验证补发与校验
- `GET /api/v1/auth/oauth/{provider}/start?redirectUri=` / `POST /api/v1/auth/oauth/exchange` — 第三方 OAuth 登录
- `POST /api/v1/me/totp/setup` / `enable` / `disable` — 普通用户 TOTP 两步验证管理（管理员 TOTP 已在 `/api/v1/admin/me/totp/*` 开放）
- `GET /api/v1/me/identities` / `GET /api/v1/me/identities/{provider}/start?redirectUri=` / `DELETE /api/v1/me/identities/{provider}` — 第三方账号绑定管理

---

## 2. 增量同步与实时 WebSocket（`/api/v1/sync`, `/api/v1/ws`）
- `GET /api/v1/sync/bootstrap` — 首次启动拉取 `{ serverTime, assistants }`（含每助手最新消息、未读数与实时状态）
- `GET /api/v1/sync/delta?cursors={assistantId}:{seq},...&limit=100` — 按各助手游标拉取断线期间漏收增量 `{ deltas: [{ assistantId, lastSeq, lastReadSeq, unreadCount, messages }] }`
- `GET /api/v1/ws?ticket=...` — 升级为 WebSocket 长连接，收发实时事件帧（详见 [event-contracts.md](./event-contracts.md)）

---

## 3. 助手模板与多助手管理（`/api/v1/assistant-templates`, `/api/v1/assistants`）
- `GET /api/v1/assistant-templates` — 列出系统内置助手模板 `{ items }`
- `GET /api/v1/assistants?includeArchived=false` — 列出当前用户的全部助手 `{ items }`
- `POST /api/v1/assistants` — 创建新助手（可传 `templateId`、`name`、`bio`、`systemPrompt`、`modelConfig`、`toolConfig`、`pinned`）
- `GET /api/v1/assistants/{id}` / `PATCH /api/v1/assistants/{id}` / `DELETE /api/v1/assistants/{id}` — 查询、更新或软删助手

---

## 4. 消息、已读状态与运行控制
- `GET /api/v1/assistants/{id}/messages?beforeSeq=&afterSeq=&limit=` — 按 `seq` 分页拉取助手时间线消息 `{ items }`
- `POST /api/v1/assistants/{id}/messages` — 发送用户消息（`clientMsgId`, `contentText`, `parts`, `replyToSeq`），同事务落库并通过 Debezium Outbox 派发至 Temporal `AssistantLoopWorkflow`，返回持久化后的 `Message`
- `POST /api/v1/assistants/{id}/read` — 上报已读游标 `{ lastReadSeq }`，返回 `{ lastReadSeq, unreadCount }` 并广播 `assistant.unread_updated`
- `POST /api/v1/runs/{runId}/cancel` — 取消运行中的 Agent Run（写 Redis 快通道标志 + Outbox 通知 Temporal 取消并级联中止所有子分身）
- `GET /api/v1/assistants/{id}/approvals?status=pending` — 查询助手待审批或历史高危工具审批单 `{ items }`
- `POST /api/v1/approvals/{approvalId}/decide` — 用户在气泡审批选项卡点击允许/拒绝（`{ decision: "approved" | "rejected", note? }`），校验归属与过期时间后更新审批单、广播 `approval.resolved` 并经 Outbox 唤醒挂起的 Temporal 工作流

---

## 5. 定时日程与入站 Webhook
- **日程（Schedules）**
  - `GET /api/v1/schedules` — 列出用户全部助手的日程 `{ items }`
  - `GET /api/v1/assistants/{id}/schedules` / `POST /api/v1/assistants/{id}/schedules` — 查询或创建助手日程（`scheduleType: cron/once/interval`, `cronExpr`, `intervalMinutes`, `runAt`, `timezone`, `promptPayload`, `enabled`）
  - `PATCH /api/v1/schedules/{scheduleId}` / `DELETE /api/v1/schedules/{scheduleId}` — 更新或删除日程
- **入站 Webhook（Webhooks）**
  - `GET /api/v1/assistants/{id}/webhooks` / `POST /api/v1/assistants/{id}/webhooks` — 查询或创建助手入站 Webhook（创建时返回一次性明文 `token` 与回调 `path`）
  - `PATCH /api/v1/webhooks/{webhookId}` / `POST /api/v1/webhooks/{webhookId}/rotate` / `DELETE /api/v1/webhooks/{webhookId}` — 启停、轮换令牌或删除
  - `POST /api/v1/hooks/{token}` — 公开入站触发端点（无需用户 JWT，验令牌哈希 + 限流后经 Outbox 唤醒对应助手）

---

## 6. 分助手记忆、媒体资产与扩展工具
- **分助手热记忆（Core Memory）**
  - `GET /api/v1/assistants/{id}/core-memory` — 返回该助手的章节树与 `latestRev`
  - `DELETE /api/v1/assistants/{id}/core-memory/entries/{entryId}` — 删除指定记忆条目
- **媒体预签名分片上传与下载（直传 RustFS/S3）**
  - `POST /api/v1/media/uploads/init` — 初始化分片上传会话（请求 `{ filename, mimeType, sizeBytes }`，上限 2 GiB），返回 `{ asset: MediaAsset, partBytes }`
  - `POST /api/v1/media/uploads/{assetId}/parts/{partNumber}` — 为 1-based 分片签发一次性 S3 `UploadPart` 预签名地址 `{ url, headers }`（客户端携带 `credentials: 'omit'` 直传 `PUT`）
  - `POST /api/v1/media/uploads/{assetId}/complete` — 后端向 RustFS 查询已上传分片（`ListParts`）、校验分片完整性与总字节数后执行 `CompleteMultipartUpload`，将 `uploadStatus` 置为 `uploaded` 并返回 `MediaAsset`
  - `DELETE /api/v1/media/uploads/{assetId}` — 取消或清理未完成的分片上传（调用 `AbortMultipartUpload` 并将状态标记为 `failed`），返回 `204 No Content`
  - `GET /api/v1/media/{assetId}/url` — 校验归属权与 `uploaded` 状态后签发短效下载及缩略图地址 `{ assetId, url, thumbnailUrl?, expiresAt }`
- **工具清单与个人 MCP 服务**
  - `GET /api/v1/tools` — 列出可用工具清单 `{ items }`
  - `GET /api/v1/mcp-servers` / `POST /api/v1/mcp-servers` / `PATCH /api/v1/mcp-servers/{id}` / `DELETE /api/v1/mcp-servers/{id}` — 管理个人 HTTP MCP 服务
- **助手工作区文件（供沙箱工具与 Web 端统一访问）**
  - `GET /api/v1/assistants/{id}/workspace/tree` / `GET|PUT /file` / `POST /mkdir` / `POST /move` / `DELETE /node` / `GET /search`

---

## 7. 计费账本与月度汇总（`/api/v1/credits`）
- `GET /api/v1/credits/account` — 返回 `{ userId, balanceUsdMicros, reservedUsdMicros, availableUsdMicros, status, updatedAt }`
- `GET /api/v1/credits/summary?month=YYYY-MM&tzOffset=480` — 返回当月汇总（`account`, `totals`, 每日 `days` 供月度消费热力图渲染）
- `GET /api/v1/credits/ledger?month=&tzOffset=&category=&limit=30&offset=0` — 分页不可变账本流水 `{ items }`

---

## 8. 管理后台、风控与 ClickHouse 分析（`/api/v1/admin/*`）
- `POST /api/v1/admin/auth/login` / `POST /api/v1/admin/auth/mfa` — 独立管理员登录（按 IP 与邮箱防爆破限流；开启 TOTP 两步验证时返回 `{ mfaRequired: true, mfaToken }`，单次挑战令牌限尝试 5 次且校验成功后立即一次性作废，随后创建 `admin_sessions`）
- `GET /api/v1/admin/me` / `POST /api/v1/admin/me/password` / `POST /api/v1/admin/me/totp/{setup,enable,disable}` / `GET /api/v1/admin/me/sessions` / `DELETE /api/v1/admin/me/sessions/{sessionId}` — 管理员自身安全设置（修改密码自动吊销其他会话、两步验证绑定/恢复码/关闭、活跃会话管理）
- `GET /api/v1/admin/admins` / `POST /api/v1/admin/admins` / `PATCH /api/v1/admin/admins/{adminId}` — 多管理员账号与角色（`super_admin` / `admin` / `auditor`）管理（创建与变更需 `super_admin` 权限，防自我降权/自我停用，停用立即吊销全部会话）
- `GET /api/v1/models?modelType=chat` — 已登录用户查询当前启用的可用模型目录 `{ items }`
- `GET /api/v1/admin/overview?from=&to=&userId=` — 平台运营大屏总览（ClickHouse 指标：当期与上一等长周期环比 `previous`、自适应分桶时序 `timeSeries`、请求量/失败数/Token/Prompt Cache 命中率、TTFT & 总耗时 P50/P95/P99、工具调用与安全审核漏斗 `reviewFunnel`、Top 工具 `toolBreakdowns`、角色与来源成本归因 `roleBreakdowns`、错误分布 `errorBreakdowns`、模型效能 `modelBreakdowns`、经 PG 回填真实名称的助手排行 `assistantBreakdowns`、近期高危审计信号 `recentAlerts` + PG 实时运营计数 `operational`）
- `GET /api/v1/admin/users?q=&status=&limit=50&offset=0` / `PATCH /api/v1/admin/users/{userId}` — 用户检索、停用/恢复（停用同步吊销全部活跃设备会话）与昵称修改
- `GET /api/v1/admin/credits/accounts?q=&status=&limit=50&offset=0` / `GET /api/v1/admin/credits/accounts/{userId}/ledger` / `PATCH /api/v1/admin/credits/accounts/{userId}/status` / `POST /api/v1/admin/credits/{userId}/adjust` — 额度账户查询、流水查看、冻结/解冻与手工调账（写入不可变账本）
- `GET|POST /api/v1/admin/assistant-templates` / `PATCH|DELETE /api/v1/admin/assistant-templates/{templateId}` — 内置助手模板管理（变更自动广播失效 Caffeine 缓存）
- `GET /api/v1/admin/runs?status=&minSteps=&limit=50&offset=0` / `GET /api/v1/admin/runs/{runId}/trace` — 运行记录检索与完整时间线追踪（含工具调用、子分身与审批记录）
- `GET /api/v1/admin/tool-calls?status=&reviewDecision=&toolName=&limit=50&offset=0` / `GET /api/v1/admin/approvals?status=&limit=50&offset=0` — 工具调用审核与用户敏感审批单追踪
- `GET /api/v1/admin/webhooks?q=&limit=50&offset=0` / `PATCH /api/v1/admin/webhooks/{webhookId}` — 全站入站 Webhook 列表与管理员禁用管控
- `GET|POST /api/v1/admin/providers?category=` / `PATCH /api/v1/admin/providers/{providerId}` / `PATCH /api/v1/admin/providers/{providerId}/enabled` / `POST /api/v1/admin/providers/{providerId}/test` / `GET /api/v1/admin/providers/{providerId}/upstream-models` / `DELETE /api/v1/admin/providers/{providerId}` — 大模型（`category=llm`）、联网搜索（`category=search`，Tavily）与浏览器沙箱（`category=sandbox`，E2B）服务商动态管理、密钥脱敏/轮换/清除、超时与缓存配置、一键连通性测试及上游 `/models` 模型与单价拉取
- `GET /api/v1/admin/providers/{providerId}/sandbox-template` / `POST /api/v1/admin/providers/{providerId}/sandbox-template/build` / `GET /api/v1/admin/providers/{providerId}/sandbox-template/builds/{buildId}?templateId=` — E2B 沙箱模板存在性检测、触发 E2B Build System 2.0 云端模板构建（默认基于 `debian:bookworm-slim` + Release 静态二进制，零 GHCR 占用；支持可选自定义镜像）与构建状态/实时日志轮询
- `GET|POST /api/v1/admin/models` / `PATCH|DELETE /api/v1/admin/models/{id}` / `GET|POST /api/v1/admin/prices` — 可用模型目录（`chat` / `embedding`、上下文窗口、向量维度、默认思考深度、支持 OpenRouter `provider` 路由分组与扩展配置的 `metadata` JSON 对象）与模型价格表管理（变更自动广播 Redis Pub/Sub 失效各节点 Caffeine 缓存）
- `GET|PATCH /api/v1/admin/settings` — 全局系统运行参数配置（对话/审核/压缩/向量 4 类角色默认模型与思考深度、上下文容量/压缩阈值、步数保护与消息合并窗口；写 PG + Redis Pub/Sub 全集群热生效）
- `GET|PATCH /api/v1/admin/settings/auth-security` — 注册安全与防刷配置（公开注册热开关、一次性临时邮箱拦截、Cloudflare Turnstile 开关/Site Key/加密 Secret Key/允许域名白名单）
- `GET|PATCH /api/v1/admin/settings/smtp` / `POST /api/v1/admin/settings/smtp/test` — 管理后台 SMTP 发信服务器与注册邮箱验证热配置（主机、端口、SSL/STARTTLS/不加密、用户名、AES-GCM 加密密码、发件人地址/名称、强制邮箱验证开关）及一键发送测试邮件连通性探测
- `GET|PUT /api/v1/admin/risk/policy` / `GET /api/v1/admin/risk/policy/history` — 读取/发布新版本风控 AVC 策略与历史版本回溯（写 PG + Redis Pub/Sub 全集群热生效）
- `GET /api/v1/admin/audit/logs?userId=&category=&action=&severity=&outcome=&q=&from=&to=&limit=50&offset=0` — 多维审计与工具拦截检索（ClickHouse 优先，不可用自动降级 PostgreSQL）

---

## 9. 浏览器专属沙箱控制面与独立热点网关（按需开启）
> 当管理后台未启用有效 E2B 沙箱服务商且未开启本地 `local` 调试模式时返回 `501 browser_disabled`；在管理后台启用 E2B 服务商后 `api` / `worker` 自动热生效，由 `api` 提供控制面、由独立无状态 `browser-gateway`（默认 `:8085`）承载高带宽浏览器实时画面 WebSocket 数据面，且响应绝不暴露 `dekWrapped` / `envdTokenEnc` / `trafficTokenEnc` 等加密凭据字段：

- `GET /api/v1/assistants/{id}/browser` — 查询该助手浏览器沙箱状态（`BrowserSandbox`）
- `POST /api/v1/assistants/{id}/browser/start` — 唤醒或创建浏览器沙箱（支持 `e2b` / `local` 模式，按 `assistantId` 分布式加锁防并发孤儿 VM），签发短效票据写入 Redis Hash（`yuki:{env}:browser:ticket:{token}`），返回 `{ browser, viewer: { rfbWsUrl, controlWsUrl, vncPassword, expiresAt, runtimeRemainingSec }, pendingTakeover }`
- `POST /api/v1/assistants/{id}/browser/pause` — 广播 `yuki:{env}:browser:evict` 立即断开活跃观看连接、回写工作区、优雅停止受控 Chromium 进程并触发 Restic DEK 加密快照（`/workspace` + `/home/user/.chrome-profile`）后暂停沙箱并上报 `sandbox_seconds`
- `DELETE /api/v1/assistants/{id}/browser` — 广播踢线并销毁当前浏览器沙箱实例（保留历史 Restic 加密快照与 DEK）
- `GET /api/v1/assistants/{id}/browser/takeover/pending` — 查询当前待处理的人工接管请求 `{ takeover }`（含 `initiatedBy: "user" | "agent"`）
- `POST /api/v1/assistants/{id}/browser/takeover/claim` — 用户主动打断并接管浏览器控制权（`{ note? }`，幂等）：立即设置每助手 Redis 接管写锁、持久化 `pending` 接管记录；若助手存在运行中的 Root Run，同时向 L0 上下文写入打断记录并发布 `assistant.steering.injected` 事件注入 `<mid_loop_steering>`（助手空闲时不误启新 Run）
- `POST /api/v1/assistants/{id}/browser/takeover/{takeoverId}/resolve` — 交还或取消人工接管（`{ action: "completed" | "cancelled", note?, resume? }`）：立即释放接管写锁；Agent 发起的接管通过 `assistant.approval.decided` 恢复挂起的 Temporal Run；用户主动打断的接管写入 L0 交还上下文并在 `resume=true`（打断运行中任务时默认开启）时通过 Steering 或轻量续跑唤醒 Agent 查看最新页面继续执行
- `GET {browser-gateway}/healthz` — Go 网关探活与当前活跃中继会话数 `{ status, activeSessions }`
- `GET {browser-gateway}/metrics` — Prometheus 指标暴露（活跃会话、累计连接、踢线次数与上下行字节数）
- `WS {browser-gateway}/ws/rfb?ticket=...` — 校验 `Origin`（对齐 `YUKI_CORS_ALLOWED_ORIGINS`，放行无 Origin 原生客户端与 `tauri://`）、单助手并发连接上限与 Redis 票据后，携带 `X-Yuki-Sandbox-Token` 双向二进制透传至沙箱 `sandbox/daemon`（`:6080` → 最大化 Chromium `Xvnc :5900`）
- `WS {browser-gateway}/ws/control?ticket=...` — 双向 JSON 文本控制通道，支持客户端 `ping` / `inject_text`（优先 CDP `Input.insertText` 注入，避免覆盖剪贴板，无 CDP 时降级 X11）/ `get_state` / `nav`（轻量前进/后退/刷新/切 Tab）与服务端 `pong` / `browser_state` / `clipboard_changed`
- 沙箱内部控制接口（由 `BrowserDaemonClient` 凭 `X-Yuki-Sandbox-Token` 内部调用，不直接对终端用户暴露）：
  - `GET /api/browser/tabs`、`POST /api/browser/navigate`（仅允许 `http/https`，拦截私有/回环/metadata 地址）、`POST /api/browser/snapshot`（零 DOM 污染内存引用 + 穿透 Shadow DOM 与同源 iframe + 弹窗/下载/控制台诊断 + 默认 JPEG 截图）、`POST /api/browser/act`（含 `click`/`double_click`/`right_click`/`click_at`/`drag`/`fill`/`type`/`press` 组合键/`select`/`scroll` 容器/`upload_file`/`wait`/`wait_for`/`handle_dialog`）、`POST /api/browser/eval`
  - `POST /internal/chromium/{stop,start}`（Restic 备份/恢复前后安全停启受控 Chromium 进程）
  - `POST /api/shell/exec`（`/workspace` 隔离 Shell 数据处理）、`GET|PUT /api/files?path=...`（工作区增量文件同步）
