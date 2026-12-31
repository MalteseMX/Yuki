<div align="center">
  <img src="assets/logo.svg" alt="Yuki Logo" width="88" height="88" style="border-radius: 22px;" />
  <h1>Yuki</h1>
  <p><strong>开源、可自部署的个人 AI 伙伴（Muse / Grok Bot）。</strong></p>
  <p>不再是冷冰冰的一问一答：它拥有持久记忆、独立沙箱与真实浏览器，能替你完成复杂任务，也会在合适的时机主动找你聊天。</p>
  <p>
    <a href="https://yuki.maltese.app">官网</a> ·
    <a href="docs/architecture.md">架构文档</a> ·
    <a href="https://github.com/MalteseMX/Yuki/releases">客户端下载</a>
  </p>
  <p>
    <a href="https://linux.do/"><img src="https://img.shields.io/badge/Linux.do-Community-1C1C1E?style=flat-square&labelColor=FFB003" alt="Linux.do" /></a>
    <a href="LICENSE"><img src="https://img.shields.io/badge/License-Apache%202.0-blue.svg" alt="License: Apache 2.0" /></a>
    <img src="https://img.shields.io/badge/Java-21-ED8B00?style=flat-square" alt="Java 21" />
    <img src="https://img.shields.io/badge/Spring%20Boot-4.1-6DB33F?style=flat-square" alt="Spring Boot 4.1" />
    <img src="https://img.shields.io/badge/Go-Gateway%20%26%20Daemon-00ADD8?style=flat-square" alt="Go" />
    <img src="https://img.shields.io/badge/Rust-V8%20Sandbox-DEA584?style=flat-square" alt="Rust" />
  </p>
</div>

**Yuki** 是一个开源、可自部署的个人 AI Agent 平台。与传统的一问一答聊天框不同，Yuki 里的每个助手都是一个长期在线的独立个体：你可以同时拥有多位性格与专长各异的助手，它们会在持久记忆中记住你的习惯与正在推进的事情，能在隔离沙箱里写代码、操作真实浏览器、调用你的个人 MCP 工具，也能通过日程提醒和 Webhook 在关键时刻主动联系你。

> [!NOTE]
> 项目目前仍处于早期开发阶段，可能存在若干 Bug。欢迎通过 Issue 反馈问题，我会尽快跟进修复。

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
      <br /><sub>长期记忆</sub>
    </td>
    <td align="center" valign="top" width="20%">
      <img src="assets/multimodal.jpg" alt="聊天内多模态图片问答" width="200" />
      <br /><sub>图片问答</sub>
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
      <img src="assets/detail.png" alt="管理后台执行追踪" width="320" />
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

## 核心亮点

- **打破一问一答，真正主动的 AI 伙伴**：支持创建多个独立助手，各自拥有专属人设、模型、对话时间线、定时日程与 Webhook。助手可以连续表达、主动提醒、跟踪外部事件并在合适的时候主动找你聊。
- **跨时间生长的长期记忆**：通过核心记忆 + 时序知识图谱（Neo4j）+ 原始记录精准回溯（PostgreSQL `pg_bigm`），既能持续记住你的偏好、关系与事实变化，也能随时翻查过往对话、代码与工具输出，聊再久也不会“失忆”。
- **能自己动手的隔离执行环境**：每个助手都拥有独立的持久化工作区，支持联网搜索与自定义 MCP 工具；按需开启隔离 V8（Rust `deno_core`）代码执行与浏览器沙箱（真实 Chromium + 实时画面观看与接管 + Shell 数据处理），重度任务还能自动派生子分身并行完成。
- **可控、可审计的安全护栏**：内置多层风控与独立安全审查，高危操作会在聊天气泡内弹出审批卡片，由你一键确认放行或拒绝；配套完整管理后台，一站式管理模型渠道、风控策略、额度计费与全链路审计。
- **面向长期在线设计的工程底座**：Java 21 虚拟线程 + Spring Boot 4.1 后端、PostgreSQL + Kafka + Temporal 持久化工作流、ClickHouse 遥测审计、独立 Go 高并发浏览器转发网关与 Expo 原生移动端 App，开箱支持全栈自托管。

---

## 快速自部署

Yuki 支持按需分级部署——核心模式不需要任何沙箱环境，JS 代码沙箱与浏览器沙箱均可随时按需开启。

| 部署模式 | 包含能力 | 额外依赖 |
| :--- | :--- | :--- |
| **核心模式** | 多助手对话、长期记忆、子分身并行、持久化工作区、定时日程、Webhook、联网搜索、MCP 工具 | Docker Compose + Java 21 |
| **+ 代码执行沙箱** | 新增隔离 JavaScript 运行与程序化工具编排（`run_code`） | Rust（或直接拉取 GHCR 镜像） |
| **+ 浏览器沙箱** | 新增每助手专属 Chromium 自动化、实时画面观看、Shell 数据处理与加密快照 | E2B API Key 或本地 Docker + Go |

### 1. 服务器一键生产部署（推荐：`docker compose up -d`）

在服务器上拉取仓库后，一键生成高强度随机密钥 `.env` 并直接启动全部前后端与中间件（含自动创建 Kafka Topic、Flyway 数据库迁移、Debezium Outbox 注册、RustFS Bucket 初始化与初始管理员引导）：

```bash
# 1. 生成生产级随机密钥 .env（填写你的实际域名）
./scripts/init-env.sh --domain yuki.example.com --admin-email admin@example.com

# 2. 一键启动全栈（前后端 + 中间件 + 自动初始化）
docker compose up -d

# 如尚未拉取预构建镜像或修改了本地源码，可加 --build 从源码构建启动：
# docker compose up -d --build
```

启动完成后，所有应用入口默认仅绑定 `127.0.0.1`（中间件全内网隔离无公网端口），参考 [infra/nginx/yuki.host.conf.example](infra/nginx/yuki.host.conf.example) 在宿主机 Nginx 配置域名与 HTTPS 证书即可上线：
- Web 端：`127.0.0.1:3000`（内置 `/api/`、`/api/v1/ws`、`/ws/` 反代）
- 管理后台：`127.0.0.1:3001`（内置 `/api/` 反代）
- API 直连（移动端 / 桌面端）：`127.0.0.1:8080`
- RustFS S3 公网入口：`127.0.0.1:9000`

### 2. 本地源码开发模式

本地开发仅拉起中间件时使用 `docker-compose.dev.yaml`：

```bash
cp .env.example .env
docker compose -f docker-compose.dev.yaml up -d
set -a && source .env && set +a
./infra/debezium/register-connector.sh
```

随后分别启动本地 `api`、`worker` 与前端开发服务器：

加载环境变量后启动 `api` 与 `worker`（首次启动自动建表并初始化管理员）：

```bash
set -a && source .env && set +a

cd backend
./mvnw -B -pl api spring-boot:run      # REST API & WebSocket（:8080）
./mvnw -B -pl worker spring-boot:run   # 工作流、记忆、消息派发与后台任务
```

### 4. 启动管理后台（`frontend/admin`）

```bash
pnpm --dir frontend/admin install
pnpm --dir frontend/admin dev          # 开发模式（:5173，自动代理 /api 到 :8080）
```

生产环境可执行 `pnpm --dir frontend/admin build` 托管静态产物，登录初始管理员账号即可配置模型渠道、全局参数、风控策略与用户额度。

### 5. 连接移动端 App（`frontend/app`）

**方式 A：直接下载 APK（推荐）**
1. 前往 [Releases](https://github.com/MalteseMX/Yuki/releases) 下载安装最新 Android APK。
2. 在登录页点击右上角 `•••` → **服务器地址**，填写你的服务地址（如 `https://yuki.example.com`，直接与 Web 端共用同一域名即可），测试通过后保存即可。

**方式 B：本地构建调试**（需 Android Studio / SDK + NDK）

```bash
pnpm --dir frontend/app install
pnpm --dir frontend/app android

# USB 调试本地后端时转发端口
adb reverse tcp:8080 tcp:8080
adb reverse tcp:8085 tcp:8085
```

### 6. 按需开启：JS 代码沙箱（`sandbox/js_runtime`）

```bash
cargo build --release --manifest-path sandbox/js_runtime/Cargo.toml
./sandbox/js_runtime/target/release/js_runtime --listen 127.0.0.1:50055
```

在 `.env` 中启用后重启 `worker`：

```env
YUKI_PTC_ENABLED=true
YUKI_JS_RUNTIME_ADDRESS=localhost:50055
```

### 7. 按需开启：浏览器沙箱与转发网关

**云端 E2B 模式（推荐，零环境变量配置）**：
无需在 `.env` 配置任何 E2B Key。启动服务后直接进入管理后台 **模型与服务商 → 沙箱服务商**，填入 E2B API Key 并保存——后台会自动检测目标模板（默认 `yuki-browser-v1`）是否存在，若不存在则通过 E2B Build System 2.0 在 E2B 云端自动构建模板（基于 `debian:bookworm-slim` + Release 中的 `yuki-daemon-linux-amd64` 静态二进制，零 GHCR 占用），启用后 `api` 与 `worker` 热生效、无需重启容器。

**本地 Docker 调试模式**：
如需在本地 Docker 运行沙箱，可先构建镜像并在 `.env` 开启 `local` 模式：

```bash
docker build -f sandbox/browser/Dockerfile -t yuki-browser:local sandbox/
```

```env
YUKI_BROWSER_ENABLED=true
YUKI_BROWSER_MODE=local
YUKI_BROWSER_GATEWAY_PORT=8085
YUKI_BROWSER_GATEWAY_BASE_URL=ws://127.0.0.1:8085
YUKI_BROWSER_RESTIC_ENABLED=true       # 可选：开启加密快照备份
```

再启动独立的 Go 浏览器转发网关：

```bash
set -a && source .env && set +a
cd backend/browser-gateway
go run .                               # 浏览器画面与控制流转发网关（:8085）
```

---

## 各端独立发版（CI / Release）

各端按独立 Tag 前缀触发对应的 GitHub Actions Workflow 与独立 Release，互不阻塞：

| 目标端 | Tag 前缀 | Workflow | 主要产物 |
|---|---|---|---|
| **后端服务端** | `server-v*` | `.github/workflows/release-server.yml` | `yuki-api` / `yuki-worker` / `yuki-js-runtime` / `yuki-browser-gateway` 镜像、服务端部署包、`yuki-daemon-linux-amd64`（并同步至 `sandbox-daemon` 滚动 Release） |
| **Web 客户端** | `web-v*` | `.github/workflows/release-web.yml` | `ghcr.io/<owner>/yuki-web:<ver>` 镜像 |
| **管理后台** | `admin-v*` | `.github/workflows/release-admin.yml` | `ghcr.io/<owner>/yuki-admin:<ver>` 镜像 |
| **PostgreSQL 镜像** | 自动（修改 `infra/postgres/Dockerfile` 推送 `main`）或手动触发 | `.github/workflows/release-postgres.yml` | `ghcr.io/<owner>/yuki-postgres:17-bigm-<PG_BIGM_VERSION>`（按内容版本标签复用，未变更时服务端发版自动跳过编译） |
| **Android** | `android-v*` | `.github/workflows/release-android.yml` | 64 位分架构 APK（`arm64-v8a`、`x86_64`） |
| **iOS** | `ios-v*` | `.github/workflows/release-ios.yml` | 未签名 `arm64` `.ipa` |
| **Desktop** | `desktop-v*` | `.github/workflows/release-desktop.yml` | Windows（`.exe`/`.msi`）、macOS（`arm64`/`x64` `.dmg`）、Linux（`.AppImage`/`.deb`） |

---

## 技术文档

- [系统架构与模块边界](docs/architecture.md)
- [长期记忆架构设计](docs/memory-design.md)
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
    <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/svg?repos=MalteseMX%2FYuki&amp;type=Date&amp;theme=dark" />
    <img src="https://api.star-history.com/svg?repos=MalteseMX%2FYuki&amp;type=Date" alt="Yuki GitHub star history chart" />
  </picture>
</a>

---

## 开源协议

Apache License 2.0 © 2026 **MalteseMX**，详见 [LICENSE](LICENSE)。
