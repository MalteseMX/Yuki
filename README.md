<div align="center">
  <img src="assets/logo.svg" alt="Yuki Logo" width="88" height="88" style="border-radius: 22px;" />
  <h1>Yuki</h1>
  <p><strong>An open-source, self-hostable Muse / Grok Bot.</strong></p>
  <p>No longer one-question, one-answer like ChatGPT: it completes complex tasks in an isolated sandbox, remembers your context over time, and even reaches out to chat on its own.</p>
  <p>
    <a href="README.md">English</a> ·
    <a href="https://yuki.maltese.app">Website</a>
  </p>
  <p>
    <a href="https://linux.do/"><img src="https://img.shields.io/badge/Linux.do-Community-1C1C1E?style=flat-square&labelColor=FFB003" alt="Linux.do" /></a>
    <a href="LICENSE"><img src="https://img.shields.io/badge/License-Apache%202.0-blue.svg" alt="License: Apache 2.0" /></a>
    <img src="https://img.shields.io/badge/Java-21%20Virtual%20Threads-ED8B00?style=flat-square" alt="Java 21" />
    <img src="https://img.shields.io/badge/Spring%20Boot-4.1-6DB33F?style=flat-square" alt="Spring Boot 4.1" />
  </p>
</div>

**Yuki** is an open-source, self-hostable **Muse / Grok Bot**. Rather than another request-and-reply chat window like ChatGPT, each assistant runs as a persistent personal agent: it can execute code, manage a persistent workspace, control a browser-only sandbox with shell data processing, and call custom MCP tools to finish complex tasks; it continuously remembers your preferences, ongoing projects, and context via Memory V2 (Neo4j temporal knowledge graph + PostgreSQL context recall); and with Temporal schedules and inbound webhooks, it can proactively reach out to chat, share updates, and follow up when it matters.

> [!NOTE]
> The project is currently in an early stage of development and may contain a number of bugs. If you encounter any issues, please report them in issues, and I will do my best to fix them.

---

## Screenshots

<table>
  <tr>
    <td align="center" valign="top" width="20%">
      <img src="assets/interact.jpg" alt="Yuki sharing a story in chat" width="200" />
      <br /><sub>Proactive sharing</sub>
    </td>
    <td align="center" valign="top" width="20%">
      <img src="assets/memory.jpg" alt="Assistant memory screen" width="200" />
      <br /><sub>Assistant memory</sub>
    </td>
    <td align="center" valign="top" width="20%">
      <img src="assets/multimodal.jpg" alt="Image question and answer in chat" width="200" />
      <br /><sub>Image questions</sub>
    </td>
    <td align="center" valign="top" width="20%">
      <img src="assets/schedule.jpg" alt="Calendar with upcoming reminders" width="200" />
      <br /><sub>Scheduled reminders</sub>
    </td>
    <td align="center" valign="top" width="20%">
      <img src="assets/browser_sandbox.jpg" alt="Product availability checked in a browser" width="200" />
      <br /><sub>Browser sandbox</sub>
    </td>
  </tr>
</table>

<table>
  <tr>
    <td align="center" width="33%">
      <img src="assets/detail.png" alt="Admin run trace with tool calls" width="320" />
      <br /><sub>Run trace</sub>
    </td>
    <td align="center" width="33%">
      <img src="assets/audit.png" alt="Admin security audit log" width="320" />
      <br /><sub>Security audit</sub>
    </td>
    <td align="center" width="33%">
      <img src="assets/policy.png" alt="Per-user risk policy settings" width="320" />
      <br /><sub>Risk policies</sub>
    </td>
  </tr>
</table>

---

## Highlights

- **Multi-Assistant Event-Driven IM**: Create multiple independent assistants per user with dedicated personas, models, timelines, schedules, webhooks, and persistent workspaces, delivered over WebSocket (`/api/v1/ws`) with delta sync (`/api/v1/sync/delta`).
- **Memory V2 (L0–L2 + Context History Recall)**: Active epoch context with 80% synchronous compaction (`L0`), incremental `Core Memory` delta injection (`L1`), an agent-driven **Neo4j 5.x** dual-layer temporal knowledge graph (`Entity` + bitemporal `RELATES_TO` + timeline `Episode` with native HNSW vector search, `L2`), and zero-tokenizer PostgreSQL context history recall (`context_history_fetch`, `context_item_read`, multi-pattern `context_grep` via `pg_trgm`).
- **Ephemeral Sub-Agents & Three-Tier Safety Gate**: Main assistants can spawn isolated depth-1 Temporal child workflows (`spawn_subagent`) with scoped permissions. Every tool call passes through an in-memory static AVC policy cache, an isolated fail-closed LLM reviewer, and in-chat user approval cards for sensitive actions.
- **Production-Grade Backbone**: Java 21 virtual threads + Spring Boot 4.1 + jOOQ, PostgreSQL 17 logical WAL + Debezium CDC Outbox → Apache Kafka, Temporal workflows, Redis 7 rate limiting & Pub/Sub, TCC micro-USD credit ledger, RustFS S3 storage, ClickHouse 25.8 analytics & audit logs, and OpenTelemetry tracing.
- **Optional Sandboxes**: Rust `deno_core` (V8) gRPC JavaScript sandbox (`sandbox/js_runtime`) for Programmatic Tool Calling (`run_code`), plus a browser-only Chromium + shell sandbox (`sandbox/browser` + Go CDP/shell `sandbox/daemon`, supporting E2B and local/Docker modes) with DEK-encrypted Restic backups and a stateless zero-DB WebSocket relay (`backend/browser-gateway`).

---

## Self-Hosting Guide

Yuki has three deployment tiers. The core deployment needs no sandbox infrastructure; the JS PTC sandbox and browser sandbox are optional.

| Mode | What you get | Extra requirements |
| :--- | :--- | :--- |
| **Core** | Endless multi-assistant chat, Memory V2 (Neo4j temporal graph + PG recall), sub-agents, persistent workspaces, schedules, webhooks, web search, personal MCP tools | Docker infrastructure (`docker-compose.yaml`) + Java 21 |
| **Core + JS PTC sandbox** | Everything above, plus isolated JavaScript execution and programmatic tool orchestration (`run_code`) | Rust toolchain (`sandbox/js_runtime`) |
| **Core + browser sandbox** | Everything above, plus per-assistant browser-only Chromium automation (CDP), live browser viewer streaming, `/workspace` shell data processing, workspace sync, and encrypted Restic snapshots | E2B API key (`yuki-browser-v1`) or local Docker (`sandbox/browser`), plus `backend/browser-gateway` |

### 1. Configure Environment

```bash
cp .env.example .env
```

Before exposing Yuki beyond localhost, update these values in `.env`:
- `YUKI_JWT_SECRET` (strong random secret, at least 64 hex characters)
- `YUKI_CREDENTIAL_KEY` (Base64-encoded 32-byte AES-GCM master key shared by `api` and `worker` for wrapping provider API keys and browser sandbox DEKs; keep it stable)
- `YUKI_BOOTSTRAP_ADMIN_EMAIL` and `YUKI_BOOTSTRAP_ADMIN_PASSWORD`
- `RUSTFS_PUBLIC_ENDPOINT` (publicly reachable S3 endpoint for presigned media URLs)
- `YUKI_CORS_ALLOWED_ORIGINS` (your Admin Console / Web origins)

LLM (OpenAI-compatible) and web search (Tavily) provider keys are optional in `.env`—you can configure, rotate, and test them directly inside the Admin Console under **Providers & Models**.

### 2. Start Infrastructure & Debezium CDC

```bash
docker compose up -d
./infra/debezium/register-connector.sh
```

This starts PostgreSQL 17 (with `wal_level=logical`), Redis 7, Apache Kafka (KRaft), Debezium Connect, ClickHouse 25.8, RustFS (S3 API on `:9000`, Console on `:9001`), Temporal (`:7233`, UI on `:8233`), and Neo4j 5 (`:7474` HTTP / `:7687` Bolt), then registers the Outbox EventRouter CDC connector.

### 3. Start Backend Services

Load `.env` and start `api` and `worker` (Flyway migrations and bootstrap admin seeding run automatically on startup):

```bash
set -a && source .env && set +a

cd backend
./mvnw -B -pl api spring-boot:run      # HTTP REST API & WebSocket (:8080)
./mvnw -B -pl worker spring-boot:run   # Temporal workflows, Kafka consumers, memory & telemetry
```

### 4. Admin Console

Run the React + shadcn Admin Console (`frontend/admin`):

```bash
pnpm --dir frontend/admin install
pnpm --dir frontend/admin dev          # Vite dev server (:5173, proxies /api to :8080)
```

For production builds, run `pnpm --dir frontend/admin build` and serve `frontend/admin/dist` behind your reverse proxy alongside the API (with WebSocket upgrade support enabled for `/api/v1/ws`). Sign in with your bootstrap admin account to configure LLM/Tavily providers, models, global system settings, risk policies, and user credits.

### 5. Connect the Mobile App (`frontend/app`)

#### Option A: Point a Prebuilt APK to Your Server (Recommended)
1. Install the Android APK from [Releases](https://github.com/MalteseMX/Yuki/releases).
2. On the **Login screen**, tap the top-right `•••` menu → **Server Address (服务器地址)**.
3. Enter your backend URL (e.g. `https://yuki-api.example.com`), tap **Test Connection** to verify latency, and tap **Save**.

#### Option B: Build Locally
Requires Android Studio (or Android SDK + NDK):

```bash
pnpm --dir frontend/app install
pnpm --dir frontend/app android
```

When debugging on a USB/ADB-connected Android device against localhost, forward the API and browser gateway ports:

```bash
adb reverse tcp:8080 tcp:8080
adb reverse tcp:8085 tcp:8085
```

### 6. Optional: JavaScript PTC Sandbox (`sandbox/js_runtime`)

`sandbox/js_runtime` is a Rust + official `deno_core` (V8) gRPC sidecar that executes isolated async JavaScript programs (`await` / `Promise.all`) with per-execution V8 heap limits, hard `IsolateHandle` timeout/cancel termination, concurrency backpressure, and bidirectional tool callbacks (`ExecuteProgram` + idempotent `ProgramJournal`):

```bash
cargo build --release --manifest-path sandbox/js_runtime/Cargo.toml
./sandbox/js_runtime/target/release/js_runtime --listen 127.0.0.1:50055
```

Enable it in `.env` and restart `worker`:

```env
YUKI_PTC_ENABLED=true
YUKI_JS_RUNTIME_ADDRESS=localhost:50055
```

### 7. Optional: Browser-Only Sandbox & Stateless Gateway

Skip this section for a core-only deployment. While `YUKI_BROWSER_ENABLED=false`, `/api/v1/assistants/{id}/browser*` returns `501 browser_disabled` and assistants still chat, remember, manage workspace files, schedule tasks, search the web, and call MCP tools.

#### 7.1 Build the Browser Sandbox Image (E2B or Local Docker)

The browser-only sandbox image (`sandbox/browser/Dockerfile`, built with context `sandbox/`) runs a single maximized Chromium instance over `Xvnc` (no desktop WM/shell apps), Restic, data-processing CLI tools (`python3`, `jq`, `curl`), and the zero-dependency Go daemon (`sandbox/daemon`, listening on `:6080` for `/ws/rfb`, `/ws/control`, Chromium CDP `/api/browser/*`, workspace shell `/api/shell/exec`, and `/api/files`):

```bash
# Build locally for local/Docker mode (or publish to E2B as yuki-browser-v1)
docker build -f sandbox/browser/Dockerfile -t yuki-browser:local sandbox/
```

#### 7.2 Configure & Start `browser-gateway`

Update `.env`:

```env
YUKI_BROWSER_ENABLED=true
# Use "e2b" (cloud Firecracker microVM) or "local" (local Docker container on :6080)
YUKI_BROWSER_MODE=e2b
YUKI_BROWSER_GATEWAY_PORT=8085
YUKI_BROWSER_GATEWAY_BASE_URL=ws://127.0.0.1:8085
YUKI_BROWSER_E2B_API_KEY=<your-e2b-api-key>
YUKI_BROWSER_E2B_TEMPLATE_ID=yuki-browser-v1
# Optional: enable DEK-encrypted Restic snapshots (/workspace + Chromium profile) to RustFS
YUKI_BROWSER_RESTIC_ENABLED=true
```

Restart `api` and `worker`, then start the independent stateless WebSocket relay (`backend/browser-gateway`, zero database dependencies—validates short-lived tickets and eviction broadcasts via Redis 7 only):

```bash
set -a && source .env && set +a
cd backend
./mvnw -B -pl browser-gateway spring-boot:run   # RFB & Control WS gateway (:8085)
```

---

## Documentation

- [Architecture & Module Boundaries](docs/architecture.md)
- [Memory V2 Design](docs/memory-v2-design.md)
- [Database Schema Design](docs/schema-design.md)
- [API & WebSocket Contracts](docs/api-contracts.md)
- [Event & Outbox Contracts](docs/event-contracts.md)
- [Contributing Guide](CONTRIBUTING.md)

---

## Friend Links

- [Linux.do](https://linux.do/)

---

## Contributors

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

## License

Apache License 2.0 © 2026 **MalteseMX**. See [LICENSE](LICENSE) for details.
