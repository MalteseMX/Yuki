# Yuki REST 与 SSE 接口契约

所有用户侧与管理侧接口统一挂载在 `/api/v1` 前缀下，采用统一信封响应（由 `api/response` 独立维护，不放入 `common`）：

```json
{
  "request_id": "req_0194f3a1...",
  "data": {},
  "error": null
}
```

错误响应：
```json
{
  "request_id": "req_0194f3a1...",
  "data": null,
  "error": {
    "code": "INSUFFICIENT_CREDITS",
    "message": "余额不足，无法发起请求",
    "fields": []
  }
}
```

---

## 1. 认证与账号（`/api/v1/auth`, `/api/v1/me`）
- `POST /api/v1/auth/register` — 邮箱注册
- `POST /api/v1/auth/login` — 登录，返回 `access_token` + `refresh_token`
- `POST /api/v1/auth/refresh` — 刷新 Access Token
- `POST /api/v1/auth/logout` — 吊销当前 Session
- `GET /api/v1/me` / `PATCH /api/v1/me` — 读取/更新个人设置（时区、默认模型、界面偏好）

---

## 2. 文件夹、对话与流式运行（图 1 核心）
- **文件夹**
  - `GET /api/v1/folders` — 列出用户所有文件夹（含各文件夹下会话列表/计数）
  - `POST /api/v1/folders` — 新建文件夹
  - `PATCH /api/v1/folders/{folderId}` / `DELETE /api/v1/folders/{folderId}` — 重命名、排序或删除
- **对话（Conversation）**
  - `GET /api/v1/conversations` — 分页查询最近会话（支持 `folder_id`、`q` 搜索、`archived` 过滤）
  - `POST /api/v1/conversations` — 创建新会话（可指定 `folder_id`、`model_name`、`reasoning_effort`）
  - `GET /api/v1/conversations/{id}` / `PATCH /api/v1/conversations/{id}` / `DELETE /api/v1/conversations/{id}`
  - `GET /api/v1/conversations/{id}/messages` — 分页拉取结构化消息列表（支持 `after_seq` / `before_seq`）
  - `GET /api/v1/conversations/{id}/context/status` — 查询当前 Epoch、Token 占比（vs 80% Compact 阈值）、Prompt Cache 命中率
  - `POST /api/v1/conversations/{id}/context/compact` — 手动触发同步 Compact
- **发消息、流式接收与运行控制（POST + SSE）**
  - `POST /api/v1/conversations/{id}/messages` — 发送用户消息（支持文本 + 已上传 `media_asset_ids` + 可选临时切换模型/推理深度）；返回 `{ message, run_id, stream_url }`；若该会话正在运行，自动作为插话（Mid-loop Steering）注入下一轮 Step 2
  - `GET /api/v1/conversations/{id}/runs/{runId}/stream` — **HTTP SSE** 消费流式输出（支持请求头 `Last-Event-ID` 断点续传）
  - `POST /api/v1/conversations/{id}/runs/{runId}/cancel` — 立即发送 Temporal 取消信号（级联中止所有子 Agent）
  - `GET /api/v1/conversations/{id}/runs/{runId}/trace` — 获取完整运行轨迹（含多 Agent 子树、工具调用详情与 Token 消耗）
- **全局事件流（SSE）**
  - `GET /api/v1/events/stream` — **HTTP SSE** 用户级全局通知（工作区文件树变更、会话更新、日程触发、余额更新）

---

## 3. 沙箱工作区文件树（图 2 核心）
- `GET /api/v1/workspace/tree` — 查询目录树（参数 `path` 默认 `""`，`depth` 默认 `2`，懒加载展开）
- `GET /api/v1/workspace/file` — 读取文件内容与元数据（参数 `path`，返回 `content`、`mime_type`、`etag`、`size_bytes`）
- `PUT /api/v1/workspace/file` — 创建或覆盖写入文件（支持 `If-Match: <etag>` 乐观锁防并发覆盖）
- `POST /api/v1/workspace/mkdir` — 创建目录
- `POST /api/v1/workspace/move` — 重命名或移动文件/目录
- `DELETE /api/v1/workspace/node` — 删除文件或目录（参数 `path`、`recursive`）
- `GET /api/v1/workspace/search` — 在工作区按文件名或内容关键字检索
- `POST /api/v1/workspace/upload` / `GET /api/v1/workspace/download` — 二进制文件上传与下载

---

## 4. 全局记忆（L1 / L2 / L3）
- `GET /api/v1/memory/core` — 获取用户全局 Core Memory 章节树与最新 `rev`
- `PUT /api/v1/memory/core/{section}/{key}` / `DELETE /api/v1/memory/core/{section}/{key}` — 用户手动维护热记忆
- `GET /api/v1/memory/episodic` — 分页/搜索全局情景记忆（支持 `q`、`tag`）
- `DELETE /api/v1/memory/episodic/{id}` — 手动作废某条情景记忆
- `POST /api/v1/memory/search` — 统一全局记忆混合检索测试接口（返回 L2 + L3 RRF 融合结果）

---

## 5. 日程（图 3 核心）与外部推送渠道
- **日程（Schedules）**
  - `GET /api/v1/schedules` — 列出日程（支持按即将触发时间分组展示）
  - `POST /api/v1/schedules` / `PATCH /api/v1/schedules/{id}` / `DELETE /api/v1/schedules/{id}`
  - `POST /api/v1/schedules/{id}/toggle` — 快捷启停开关
- **外部渠道（Telegram / Discord）**
  - `GET /api/v1/channels` — 列出已绑定的推送渠道（脱敏返回，不回传明文 Token）
  - `POST /api/v1/channels` / `PATCH /api/v1/channels/{id}` / `DELETE /api/v1/channels/{id}`
  - `POST /api/v1/channels/{id}/test` — 发送一条测试消息验证连通性

---

## 6. 多 Agent 角色、MCP 与媒体上传
- `GET /api/v1/agents` / `POST /api/v1/agents` / `PATCH /api/v1/agents/{id}` / `DELETE /api/v1/agents/{id}` — 管理内置及自定义 Sub-Agent 角色（亦可与工作区 `AGENTS.md` 同步）
- `GET /api/v1/mcp/servers` / `POST /api/v1/mcp/servers` / `POST /api/v1/mcp/servers/{id}/sync` / `DELETE /api/v1/mcp/servers/{id}` — 管理个人 MCP 服务并刷新工具清单
- `POST /api/v1/media/uploads` — 申请媒体上传（小文件直传或大文件分片预签名 URL）

---

## 7. 计费账单与个人用量
- `GET /api/v1/credits/account` — 当前可用余额、冻结额度与状态
- `GET /api/v1/credits/ledger` — 不可变账本流水（支持按月份、分类过滤）
- `GET /api/v1/credits/summary` — 月度消费汇总与每日趋势（由 ClickHouse 物化视图提供）

---

## 8. 管理后台、风控策略与 ClickHouse 分析（`/api/v1/admin/*`）
- `GET /api/v1/admin/overview` — 平台总览（基于 ClickHouse：请求量、TTFT P50/P95/P99、Prompt Cache 命中率、各模型与 Agent 角色成本占比）
- `GET /api/v1/admin/providers` / `POST` / `PATCH` / `POST /{id}/test` — 模型服务商与价格表配置
- `GET /api/v1/admin/risk/policy` / `PUT /api/v1/admin/risk/policy` — 读取/发布新版本风控 AVC 策略（写 PG + Redis Pub/Sub 全集群热生效）
- `GET /api/v1/admin/audit/logs` — 多维度安全审计与工具拦截检索（查询 ClickHouse）
- `GET /api/v1/admin/runs` / `GET /api/v1/admin/runs/{runId}/trace` — 全局运行排障与原始归档查看
- `POST /api/v1/admin/credits/{userId}/adjust` — 管理员手工调账（写入不可变账本）

---

## 9. 云桌面控制面预留（Phase 8 激活）
> 当前 Phase 0–7 保持关闭（`yuki.desktop.enabled=false` 时返回 `501 DESKTOP_DISABLED`），但契约提前锁定，保证未来接入独立 `desktop-gateway` 零改造。

- `GET /api/v1/desktop/status` — 查询当前用户云桌面状态（`cold` / `running` / `paused`）
- `POST /api/v1/desktop/start` / `POST /api/v1/desktop/pause` — 唤醒或暂停云桌面
- `POST /api/v1/desktop/viewer-ticket` — 签发 10 分钟短效票据写入 Redis，返回数据面直连地址：
  ```json
  {
    "protocol": "RFB_WS",
    "expires_at": "2026-12-14T12:10:00Z",
    "rfb_ws_url": "wss://desktop-gw.example.com/desktop/{ticket}/ws/rfb",
    "control_ws_url": "wss://desktop-gw.example.com/desktop/{ticket}/ws/control",
    "vnc_password": "..."
  }
  ```
