<div align="center">
  <img src="assets/logo.svg" alt="Yuki Logo" width="88" height="88" style="border-radius: 22px;" />
  <h1>Yuki</h1>
  <p><strong>开源、可自部署的个人长期在线 AI Agent 平台（Muse / Grok Bot）。</strong></p>
  <p>不再局限于传统的一问一答：每个助手都能在隔离沙箱中完成复杂任务、跨时间记住你的上下文与偏好，并在合适的时候主动联系你。</p>
  <p>
    <a href="https://yuki.maltese.app">官网</a> ·
    <a href="docs/architecture.md">架构文档</a> ·
    <a href="https://github.com/MalteseMX/Yuki/releases">客户端下载</a>
  </p>
  <p>
    <a href="https://linux.do/"><img src="https://img.shields.io/badge/Linux.do-Community-1C1C1E?style=flat-square&labelColor=FFB003" alt="Linux.do" /></a>
    <a href="LICENSE"><img src="https://img.shields.io/badge/License-Apache%202.0-blue.svg" alt="License: Apache 2.0" /></a>
    <img src="https://img.shields.io/badge/Java-21%20Virtual%20Threads-ED8B00?style=flat-square" alt="Java 21" />
    <img src="https://img.shields.io/badge/Spring%20Boot-4.1-6DB33F?style=flat-square" alt="Spring Boot 4.1" />
    <img src="https://img.shields.io/badge/Go-Gateway%20%26%20Daemon-00ADD8?style=flat-square" alt="Go" />
    <img src="https://img.shields.io/badge/Rust-deno__core%20V8-DEA584?style=flat-square" alt="Rust" />
  </p>
</div>

**Yuki** 是一个开源、可自部署的多助手个人 AI Agent 平台。与传统的一问一答聊天窗口不同，Yuki 中的每个助手都是一个长期在线的独立智能体：它可以在隔离环境中执行代码、维护持久化工作区、操控纯浏览器沙箱并运行 Shell 数据处理、调用个人 MCP 工具完成复杂任务；通过**记忆架构 V2（Neo4j 时序知识图谱 + PostgreSQL `pg_bigm` 原始上下文回表）**持续沉淀你的偏好、项目进展与历史事实；并依托 Temporal 定时日程与入站 Webhook，在重要时刻主动向你发消息、汇报进展或跟进事项。

> [!NOTE]
> 项目目前仍处于早期开发阶段，可能存在若干 Bug 或接口变动。如遇问题欢迎提交 Issue，我会尽快跟进修复。

---

## 界面预览

<table>
  <tr>
    <td align="center" valign="top" width="20%">
      <img src="assets/interact.jpg" alt="助手主动分享与互动" width="200" />
      <br /><sub>主动互动</sub>
    </td>
    <td align="center" valign="top" width="20%">
      <img src="assets/memory.jpg" alt="助手记忆管理界面" width="200" />
      <br /><sub>助手记忆</sub>
    </td>
    <td align="center" valign="top" width="20%">
      <img src="assets/multimodal.jpg" alt="聊天内多模态图片问答" width="200" />
      <br /><sub>多模态问答</sub>
    </td>
    <td align="center" valign="top" width="20%">
      <img src="assets/schedule.jpg" alt="定时日程与提醒" width="200" />
      <br /><sub>定时提醒</sub>
    </td>
    <td align="center" valign="top" width="20%">
      <img src="assets/browser_sandbox.jpg" alt="浏览器沙箱实时查看" width="200" />
      <br /><sub>浏览器沙箱</sub>
    </td>
  </tr>
</table>

<table>
  <tr>
    <td align="center" width="33%">
      <img src="assets/detail.png" alt="管理后台 Run 执行链路与工具调用" width="320" />
      <br /><sub>执行追踪</sub>
    </td>
    <td align="center" width="33%">
      <img src="assets/audit.png" alt="管理后台安全审计日志" width="320" />
      <br /><sub>安全审计</sub>
    </td>
    <td align="center" width="33%">
      <img src="assets/policy.png" alt="按用户配置风控策略" width="320" />
      <br /><sub>风控策略</sub>
    </td>
  </tr>
</table>

---

## 核心特性

- **多助手事件驱动 IM**：每个用户可创建多个独立助手，分别拥有独立人设、模型、消息时间线、定时日程、入站 Webhook 与持久化工作区；通过长连接 WebSocket（`/api/v1/ws`）与增量同步（`/api/v1/sync/delta`）实现多端实时收发与断线追平。
- **记忆架构 V2（L0–L2 + 原始上下文回表）**：
  - **L0 工作记忆**：按助手隔离的活跃 Epoch 上下文窗口，达到 80% 上限时同步自压缩；
  - **L1 Core Memory**：结构化常驻热记忆，按版本号做单向增量 Delta 注入，保护 Prompt Cache；
  - **L2 Neo4j 5.x 双层时序知识图谱**：由主助手通过工具自主维护 `:Entity`、双时态 `:RELATES_TO`（`valid_at` / `invalid_at` + PG 锚点）与时间线 `:Episode`，结合原生 HNSW 多语言向量索引与图遍历检索；
  - **PostgreSQL 零分词回表**：基于 `pg_bigm` 部分 GIN 索引提供 `context_history_fetch`、`context_item_read` 与多模式 `context_grep`，精准检索中英文、代码、路径与工具输出。
- **轻量 Sub-Agent 与三层安全门控**：主助手可通过 `spawn_subagent` 派生隔离上下文的深度 1 Temporal 子工作流并行处理重任务；所有工具调用均经过**内存静态 AVC 预检 → 上下文隔离 Fail-Closed LLM Reviewer 自动审批 → 高危操作聊天内气泡人工审批卡片**三层门控。
- **生产级异步与可观测底座**：Java 21 虚拟线程 + Spring Boot 4.1 + jOOQ、PostgreSQL 17 逻辑 WAL + Debezium CDC Outbox → Apache Kafka、Temporal 持久化工作流、Redis 7 RPM/TPM 限流与 Pub/Sub、TCC 微美元防透支账本、RustFS S3 对象存储、ClickHouse 25.8 遥测与审计分析，以及 OpenTelemetry 全链路追踪。
- **按需启用沙箱与 Go 热点网关**：
  - **JS PTC 沙箱（`sandbox/js_runtime`）**：基于 Rust + 官方 `deno_core`（V8）的 gRPC 隔离运行时，支持 `async/await` 与 `Promise.all` 程序化工具编排（`run_code`）；
  - **浏览器专属沙箱（`sandbox/browser` + `sandbox/daemon`）**：仅运行最大化 Chromium（无桌面环境），由零外部依赖的 Go 守护进程统一提供 VNC 画面流、原生 Chromium CDP 控制、`/workspace` 隔离 Shell 数据处理与 Restic DEK 加密快照，并配合独立无状态 Go WebSocket 网关（`backend/browser-gateway`）实现高带宽画面流与主业务 API 的物理隔离。

---

## 项目结构

```text
Yuki/
├── backend/                  # Java 21 + Spring Boot 4.1（10 个业务模块 DAG）
│   ├── common/               # 零框架公共工具、加密、常量与事件信封
│   ├── migrations/           # Flyway 数据库迁移脚本（V1__init.sql）
│   ├── domain/               # 领域模型与核心 Port 接口
│   ├── persistence/          # jOOQ 代码生成、仓储实现与 Testcontainers 集成测试
│   ├── memory/               # L1 Core Memory Delta 与 Neo4j 5.x 时序图谱实现
│   ├── audit/                # 静态 AVC 策略缓存、ClickHouse 审计与 RustFS 归档
│   ├── execution/            # 工具调度、安全门控、记忆/回表/PTC/MCP/浏览器工具
│   ├── agent/                # 认知循环、上下文装配与压缩、LLM 网关与自动审批器
│   ├── api/                  # REST API 与用户级 WebSocket Hub（:8080）
│   ├── worker/               # Temporal 工作流、Kafka 消费者与后台守护任务
│   └── browser-gateway/      # 独立 Go 无状态浏览器画面 WebSocket 转发网关（:8085）
├── sandbox/
│   ├── js_runtime/           # Rust + deno_core（V8）gRPC JS 沙箱（:50055）
│   ├── daemon/               # Go 浏览器沙箱守护进程（RFB/Control/CDP/Shell/Files）
│   └── browser/              # 浏览器专属沙箱镜像定义（Chromium + Xvnc + Restic）
├── frontend/
│   ├── admin/                # React + Vite + shadcn 管理后台（:5173）
│   └── app/                  # Expo React Native 移动端 App（Android）
├── infra/                    # PostgreSQL（pg_bigm）、Debezium、ClickHouse 等基础设施配置
├── proto/                    # gRPC Protobuf 契约
└── docs/                     # 系统架构、记忆 V2、表结构、API 与事件契约文档
```

---

## 自部署指南

Yuki 支持按需分级部署。核心模式不需要任何沙箱基础设施；JS PTC 沙箱与浏览器沙箱均可独立按需开启。

| 部署模式 | 可用能力 | 额外依赖 |
| :--- | :--- | :--- |
| **核心模式（Core）** | 多助手长期对话、记忆 V2（Neo4j 时序图谱 + PG 回表）、Sub-Agent、持久化工作区、定时日程、Webhook、联网搜索、个人 MCP 工具 | Docker 基础设施（`docker-compose.yaml`）+ Java 21 |
| **核心 + JS PTC 沙箱** | 包含上述全部能力，新增隔离 JavaScript 执行与程序化工具编排（`run_code`） | Rust 工具链（或 GHCR 镜像 `yuki-js-runtime`） |
| **核心 + 浏览器沙箱** | 包含上述全部能力，新增每助手专属 Chromium CDP 自动化、实时画面观看、`/workspace` Shell 数据处理、工作区同步与 Restic 加密快照 | E2B API Key（模板 `yuki-browser-v1`）或本地 Docker（`sandbox/browser`）+ `browser-gateway`（Go） |

> [!TIP]
> CI 会自动将 `yuki-api`、`yuki-worker`、`yuki-browser-gateway`、`yuki-js-runtime` 与带 `pg_bigm` 的 `yuki-postgres:17-bigm` 发布至 GHCR，并构建移动端 Android APK 发布至 Releases；你也可以直接按以下步骤从源码运行。

### 1. 配置环境变量

```bash
cp .env.example .env
```

对外网部署前，请务必修改 `.env` 中的以下关键配置：
- `YUKI_JWT_SECRET`：强随机密钥（建议至少 64 位十六进制字符）
- `YUKI_CREDENTIAL_KEY`：Base64 编码的 32 字节 AES-GCM 主密钥（`api` 与 `worker` 共享，用于加密上游 Provider API Key 及浏览器沙箱 DEK，请妥善保管且勿随意更换）
- `YUKI_BOOTSTRAP_ADMIN_EMAIL` / `YUKI_BOOTSTRAP_ADMIN_PASSWORD`：初始管理员账号与密码
- `RUSTFS_PUBLIC_ENDPOINT`：可供客户端访问的 S3 公网地址（用于多模态预签名链接）
- `YUKI_CORS_ALLOWED_ORIGINS`：管理后台 / Web 前端允许的跨域来源

LLM（OpenAI 兼容接口）与联网搜索（Tavily）的 API Key 无需硬编码在 `.env` 中，启动后可直接在管理后台的 **Providers & Models** 页面动态配置、轮换与连通性测试。

### 2. 启动基础设施并注册 Debezium CDC

```bash
docker compose up -d
./infra/debezium/register-connector.sh
```

该命令会启动：
- **PostgreSQL 17（内置 `pg_bigm` 与 `wal_level=logical`）**：默认拉取 `ghcr.io/maltesemx/yuki-postgres:17-bigm`（缺失时自动按 `infra/postgres/Dockerfile` 构建）
- **Redis 7**、**Apache Kafka（KRaft）**、**Debezium Connect**
- **ClickHouse 25.8**、**RustFS**（S3 API `:9000` / 控制台 `:9001`）
- **Temporal**（gRPC `:7233` / Web UI `:8233`）
- **Neo4j 5**（HTTP `:7474` / Bolt `:7687`）

并注册 PostgreSQL Outbox EventRouter CDC 连接器。

### 3. 启动后端核心服务

加载 `.env` 后分别启动 `api` 与 `worker`（启动时会自动执行 Flyway 建表迁移与管理员初始化）：

```bash
set -a && source .env && set +a

cd backend
./mvnw -B -pl api spring-boot:run      # REST API 与 WebSocket 服务（:8080）
./mvnw -B -pl worker spring-boot:run   # Temporal 工作流、Kafka 消费者、记忆与遥测
```

### 4. 启动管理后台（`frontend/admin`）

```bash
pnpm --dir frontend/admin install
pnpm --dir frontend/admin dev          # Vite 开发服务器（:5173，自动代理 /api 到 :8080）
```

生产环境可执行 `pnpm --dir frontend/admin build`，将 `frontend/admin/dist` 托管在反向代理后，并与后端 API 共享域名（记得为 `/api/v1/ws` 开启 WebSocket Upgrade）。使用初始管理员账号登录后，即可配置模型 Provider、系统参数、风控策略与用户额度。

### 5. 连接移动端 App（`frontend/app`）

#### 方式 A：下载预构建 APK 直连自建服务端（推荐）
1. 从 [Releases](https://github.com/MalteseMX/Yuki/releases) 下载并安装 Android APK。
2. 在**登录页**点击右上角 `•••` 菜单 → **服务器地址**。
3. 输入你的后端 API 地址（例如 `https://yuki-api.example.com`），点击**测试连接**确认延迟后保存即可。

#### 方式 B：本地构建调试
需要安装 Android Studio（或 Android SDK + NDK）：

```bash
pnpm --dir frontend/app install
pnpm --dir frontend/app android
```

通过 USB / ADB 调试本地后端时，转发 API 与浏览器网关端口：

```bash
adb reverse tcp:8080 tcp:8080
adb reverse tcp:8085 tcp:8085
```

### 6. 可选：启用 JavaScript PTC 沙箱（`sandbox/js_runtime`）

`sandbox/js_runtime` 是基于 Rust + 官方 `deno_core`（V8）的独立 gRPC 沙箱服务，支持每次执行独立的 V8 堆内存上限、超时/取消硬中止、并发背压以及双向流工具回调（`ExecuteProgram` + 幂等 `ProgramJournal`）：

```bash
cargo build --release --manifest-path sandbox/js_runtime/Cargo.toml
./sandbox/js_runtime/target/release/js_runtime --listen 127.0.0.1:50055
```

在 `.env` 中开启配置并重启 `worker`：

```env
YUKI_PTC_ENABLED=true
YUKI_JS_RUNTIME_ADDRESS=localhost:50055
```

### 7. 可选：启用浏览器沙箱与 Go 无状态转发网关

如果仅使用核心模式，可跳过本节。当 `YUKI_BROWSER_ENABLED=false` 时，`/api/v1/assistants/{id}/browser*` 返回 `501 browser_disabled`，不影响对话、记忆、工作区、日程、搜索与 MCP 工具。

#### 7.1 构建浏览器沙箱镜像（E2B 或本地 Docker）

浏览器沙箱镜像（`sandbox/browser/Dockerfile`，构建上下文为 `sandbox/`）仅运行最大化 Chromium + `Xvnc`、Restic、常用数据处理 CLI（`python3`、`jq`、`curl`）以及 Go 守护进程 `sandbox/daemon`（监听 `:6080`，提供 `/ws/rfb`、`/ws/control`、CDP `/api/browser/*`、`/api/shell/exec` 与 `/api/files`）：

```bash
# 本地 Docker 模式构建（E2B 云模式请直接在 E2B 侧按 sandbox/browser/Dockerfile 构建模板 yuki-browser-v1）
docker build -f sandbox/browser/Dockerfile -t yuki-browser:local sandbox/
```

#### 7.2 配置并启动 `browser-gateway`

更新 `.env`：

```env
YUKI_BROWSER_ENABLED=true
# 可选 "e2b"（云端 Firecracker 微虚拟机）或 "local"（本地 Docker 容器 :6080）
YUKI_BROWSER_MODE=e2b
YUKI_BROWSER_GATEWAY_PORT=8085
YUKI_BROWSER_GATEWAY_BASE_URL=ws://127.0.0.1:8085
YUKI_BROWSER_E2B_API_KEY=<your-e2b-api-key>
YUKI_BROWSER_E2B_TEMPLATE_ID=yuki-browser-v1
# 可选：开启基于每沙箱 DEK 加密的 Restic 快照（备份 /workspace 与 Chromium Profile 至 RustFS）
YUKI_BROWSER_RESTIC_ENABLED=true
```

重启 `api` 与 `worker` 后，启动独立的无状态 Go WebSocket 网关（零数据库依赖，仅连接 Redis 7 校验短效 Ticket 并监听踢线广播）：

```bash
set -a && source .env && set +a
cd backend/browser-gateway
go run .   # RFB & Control WebSocket 网关（:8085）
```

---

## 技术文档

- [系统架构与模块边界](docs/architecture.md)
- [记忆架构 V2 设计文档](docs/memory-v2-design.md)
- [数据库表结构设计](docs/schema-design.md)
- [API 与 WebSocket 契约](docs/api-contracts.md)
- [事件与 Outbox 契约](docs/event-contracts.md)
- [贡献指南](CONTRIBUTING.md)

---

## 友情链接

- [Linux.do](https://linux.do/)

---

## 贡献者

[![Yuki contributors](https://contrib.rocks/image?repo=MalteseMX/Yuki)](https://github.com/MalteseMX/Yuki/graphs/contributors)

---

## Star History

<a href="https://www.star-history.com/?repos=MalteseMX%2FYuki&amp;type=date">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/svg?repos=MalteseMX/Yuki&amp;type=Date&amp;theme=dark" />
    <img src="https://api.star-history.com/svg?repos=MalteseMX/Yuki&amp;type=Date" alt="Yuki GitHub star history chart" />
  </picture>
</a>

---

## 开源协议

Apache License 2.0 © 2026 **MalteseMX**，详见 [LICENSE](LICENSE)。
