# Yuki 存储与 Schema 设计

本文档定义 PostgreSQL 17（OLTP 真值源）、ClickHouse 25.8（OLAP 遥测/成本/审计分析）与 Elasticsearch 8（全局记忆混合检索）的核心表与索引设计。

所有数据库变更均由 `backend/migrations` 下的 Flyway 脚本驱动；jOOQ 实体从真实 PostgreSQL 反向工程生成（不使用 `DDLDatabase`），充分利用 PG 原生 `uuidv7()`、`jsonb`、`timestamptz` 与部分索引。

---

## 1. PostgreSQL 17（OLTP 核心表）

### 1.1 账号与安全
- **`user_accounts`**：`id (UUID PK DEFAULT uuidv7())`, `email (UNIQUE)`, `password_hash`, `display_name`, `timezone (DEFAULT 'Asia/Shanghai')`, `status (active/suspended)`, `settings_json (JSONB)`, `created_at`, `updated_at`
- **`admin_accounts`**：独立管理员表（与普通用户隔离），`id`, `email (UNIQUE)`, `password_hash`, `role`, `status`, `totp_secret_enc`, `created_at`, `updated_at`
- **`user_sessions`**：`id`, `user_id (FK)`, `refresh_token_hash`, `device_info`, `expires_at`, `revoked_at`, `created_at`
- **`oauth_identities`**：`id`, `user_id (FK)`, `provider`, `provider_user_id`, `email`, `created_at`；唯一约束 `(provider, provider_user_id)`

### 1.2 文件夹、对话与日程
- **`folders`**：`id`, `user_id (FK)`, `name`, `icon`, `sort_order`, `created_at`, `updated_at`, `deleted_at`
- **`conversations`**：
  - `id (UUID PK)`, `user_id (FK)`, `folder_id (NULLABLE FK -> folders)`
  - `title`, `default_agent_profile_id (NULLABLE FK)`, `model_name`, `reasoning_effort`, `model_config (JSONB)`
  - `current_epoch (INT NOT NULL DEFAULT 1)`
  - `last_injected_core_rev (BIGINT NOT NULL DEFAULT 0)`（记录本会话最近一次注入全局 L1 的版本号）
  - `last_seq (BIGINT NOT NULL DEFAULT 0)`（会话内单调递增消息序号）
  - `pinned (BOOLEAN)`, `archived_at`, `created_at`, `updated_at`, `deleted_at`
- **`messages`**：
  - `id (UUID PK)`, `user_id`, `conversation_id (FK)`, `run_id (NULLABLE FK)`
  - `seq (BIGINT NOT NULL)`（同一 `conversation_id` 内唯一）
  - `role (user / assistant / system)`
  - `content_text (TEXT)`、`parts_json (JSONB)`（有序存储 `reasoning`、`tool_call`、`subagent`、`text`、`image`、`file`、`citations`）
  - `created_at`
- **`schedules`**：
  - `id (UUID PK)`, `user_id (FK)`, `name`, `prompt_payload (TEXT)`
  - `schedule_kind (cron / interval / once)`, `cron_expr`, `interval_seconds`, `timezone`
  - `target_mode (new_conversation / fixed_conversation)`, `target_folder_id`, `target_conversation_id`
  - `notify_channel_binding_id (NULLABLE FK)`、`enabled (BOOLEAN)`、`temporal_schedule_id`
  - `last_triggered_at`, `next_trigger_at`, `created_at`, `updated_at`, `deleted_at`

### 1.3 Agent 角色、运行追踪与上下文（L0）
- **`agent_profiles`**：
  - `id (UUID PK)`, `user_id (NULLABLE FK，NULL 表示系统内置)`, `slug (e.g. main/researcher/coder/writer/reviewer)`, `display_name`, `description`
  - `system_prompt (TEXT)`, `model_name`, `reasoning_effort`, `allowed_tools (JSONB)`, `max_steps (INT)`, `can_write_workspace (BOOLEAN)`, `max_delegation_depth (INT DEFAULT 0)`
  - `created_at`, `updated_at`
- **`agent_runs`**：
  - `id (UUID PK)`, `user_id`, `conversation_id (FK)`
  - `root_run_id (UUID NOT NULL)`、`parent_run_id (NULLABLE FK -> agent_runs)`、`depth (INT NOT NULL DEFAULT 0)`
  - `agent_role (TEXT NOT NULL DEFAULT 'main')`、`workflow_id (TEXT NOT NULL)`
  - `trigger_type (user_message / schedule / webhook / subagent)`
  - `status (running / completed / failed / cancelled / force_stopped / insufficient_credits)`
  - `step_count`, `input_tokens`, `cached_tokens`, `output_tokens`, `reasoning_tokens`, `error_json (JSONB)`
  - `started_at`, `finished_at`
- **`context_checkpoints`**：
  - `id (BIGSERIAL PK)`, `user_id`, `conversation_id (FK)`, `epoch (INT NOT NULL)`
  - `summary_text (TEXT)`, `core_baseline_snapshot (TEXT)`, `baseline_core_rev (BIGINT)`
  - `covers_until_item_id (BIGINT)`, `covers_until_seq (BIGINT)`, `token_count (INT)`, `created_at`
  - 唯一约束 `(conversation_id, epoch)`
- **`context_items`**：
  - `id (BIGSERIAL PK)`, `user_id`, `conversation_id (FK)`, `run_id (NULLABLE FK)`
  - `epoch (INT NOT NULL)`, `step_no (INT NOT NULL)`
  - `item_type (user_message / system_reminder / reasoning / assistant_message / function_call / function_call_output)`
  - `ref_message_id (NULLABLE UUID)`, `core_rev_injected (NULLABLE BIGINT)`
  - `payload (JSONB NOT NULL)`, `search_text (TEXT)`, `token_count (INT)`, `created_at`
  - 索引：`(conversation_id, epoch, id ASC)`
- **`tool_calls`**：
  - `id (UUID PK)`（PTC 场景下为确定性 UUIDv5）
  - `user_id`, `conversation_id`, `run_id (FK)`, `epoch`, `step_no`
  - `parent_tool_call_id (NULLABLE FK -> tool_calls)`, `program_call_index (NULLABLE INT)`
  - `provider_call_id (TEXT DEFAULT '')`, `tool_name (TEXT NOT NULL)`, `arguments_json (JSONB NOT NULL)`
  - `status (running / succeeded / failed / blocked_by_reviewer / outcome_unknown)`
  - `review_decision (skipped / allow / deny)`, `review_reason (TEXT)`
  - `output_content (TEXT)`, `inspect_assets (JSONB DEFAULT '[]')`, `duration_ms (INT)`, `started_at`, `finished_at`
  - 部分唯一索引：`UNIQUE (parent_tool_call_id, program_call_index) WHERE parent_tool_call_id IS NOT NULL`
- **`agent_program_steps`**：
  - `run_id (UUID FK)`, `step_no (INT)`, `plan (JSONB)`, `result (JSONB)`
  - 主键 `(run_id, step_no)`，约束 `CHECK ((plan IS NULL) <> (result IS NULL))`

### 1.4 全局记忆（按 `user_id`，无 `assistant_id`）
- **`core_memory_sections`**：`id`, `user_id`, `slug`, `title`, `description`, `sort_order`, `created_at`；唯一约束 `(user_id, slug)`
- **`core_memory_entries`**：`id`, `user_id`, `section_id (FK)`, `key`, `value (TEXT)`, `rev (BIGINT NOT NULL)`, `updated_by (main_agent / memory_curator / user / workspace_sync)`, `updated_at`, `deleted_at`；唯一约束 `(section_id, key) WHERE deleted_at IS NULL`
- **`core_memory_revisions`**：`rev (BIGSERIAL PK)`, `user_id`, `section_slug`, `entry_key`, `op (upsert / delete)`, `value_after`, `source_run_id`, `source_step_no`, `updated_by`, `created_at`；索引 `(user_id, rev ASC)`
- **`episodic_memories`**：`id (UUID PK)`, `user_id`, `source_conversation_id (NULLABLE UUID)`, `source_run_id (NULLABLE UUID)`, `content (TEXT NOT NULL)`, `tags (TEXT[] NOT NULL DEFAULT '{}')`, `importance (SMALLINT)`, `supersedes_id (NULLABLE UUID)`, `invalidated_at`, `created_at`, `updated_at`
- **`epoch_summaries`**：`id (UUID PK)`, `user_id`, `conversation_id`, `epoch`, `status (pending / running / ready / failed / cancelled)`, `summary_md`, `summary_text`, `lang`, `source_tokens`, `summary_tokens`, `model`, `attempts`, `error_message`, `time_from`, `time_to`, `finished_at`, `indexed_at`, `created_at`, `updated_at`；唯一约束 `(conversation_id, epoch)`
- **`epoch_summary_chunks`**：`id (UUID PK)`, `summary_id (FK)`, `user_id`, `conversation_id`, `epoch`, `chunk_index`, `heading_path`, `content_md`, `content_text`, `token_count`, `lang`, `created_at`

### 1.5 工作区文件树与外部渠道
- **`workspace_nodes`**：
  - `id (UUID PK)`, `user_id (FK)`, `path (TEXT NOT NULL)`（规范化相对路径，如 `weekly-plan.md`、`research-notes/a.md`）
  - `parent_path (TEXT NOT NULL)`（根目录为 `''`）
  - `name (TEXT NOT NULL)`, `node_type (file / directory)`
  - `mime_type`, `size_bytes (BIGINT DEFAULT 0)`, `etag (TEXT)`, `version (BIGINT NOT NULL DEFAULT 1)`
  - `storage_key (TEXT)`（RustFS 对象路径）, `text_preview (TEXT)`（小文本预览/快速 grep）
  - `created_at`, `updated_at`, `deleted_at`
  - 唯一约束：`UNIQUE (user_id, path) WHERE deleted_at IS NULL`；索引：`(user_id, parent_path) WHERE deleted_at IS NULL`
- **`channel_bindings`**：
  - `id (UUID PK)`, `user_id (FK)`, `channel_type (telegram / discord)`, `name`
  - `credentials_enc (TEXT NOT NULL)`（AES-GCM 密文：Bot Token / Webhook URL）
  - `default_target_id (TEXT NOT NULL)`（Telegram Chat ID / Discord Channel ID）
  - `enabled (BOOLEAN DEFAULT true)`, `created_at`, `updated_at`, `deleted_at`
- **`media_assets`**：`id`, `user_id`, `storage_key`, `mime_type`, `filename`, `size_bytes`, `sha256`, `upload_status`, `created_at`
- **`mcp_servers`**：`id`, `user_id`, `name`, `transport_url`, `headers_enc`, `enabled`, `cached_tools_json`, `created_at`, `updated_at`

### 1.6 模型目录与 TCC 不可变微美元账本
- **`model_providers`**：`id`, `name`, `protocol (openai_responses)`, `base_url`, `api_key_enc`, `weight`, `priority`, `enabled`, `rpm_limit`, `tpm_limit`, `created_at`, `updated_at`
- **`model_prices`**：`id`, `model_name`, `input_micros_per_1m`, `cached_input_micros_per_1m`, `output_micros_per_1m`, `effective_from`, `created_at`
- **`credit_accounts`**：`user_id (UUID PK)`, `balance_micros (BIGINT NOT NULL DEFAULT 0)`, `reserved_micros (BIGINT NOT NULL DEFAULT 0)`, `frozen (BOOLEAN DEFAULT false)`, `updated_at`
  - 约束：`CHECK (reserved_micros >= 0 AND balance_micros >= reserved_micros)`
- **`credit_reservations`**（TCC 预扣单）：
  - `id (UUID PK)`, `user_id (FK)`, `idempotency_key (TEXT UNIQUE)`, `run_id (NULLABLE UUID)`, `source (chat / search / sandbox)`
  - `reserved_micros (BIGINT NOT NULL)`, `settled_micros (NULLABLE BIGINT)`, `status (reserved / settled / released / expired)`
  - `expires_at (TIMESTAMPTZ NOT NULL)`, `created_at`, `updated_at`
- **`credit_ledger`**（不可变账本流水）：
  - `id (UUID PK)`, `user_id (FK)`, `reservation_id (NULLABLE UUID)`, `idempotency_key (TEXT UNIQUE)`
  - `category (llm / search / sandbox / adjustment)`, `source (chat / compact / reviewer / curator / admin)`
  - `billable (BOOLEAN)`, `delta_micros (BIGINT NOT NULL)`（负数为扣费，正数为充值/退款）
  - `balance_after_micros (BIGINT NOT NULL)`, `metadata_json (JSONB)`, `occurred_at`

### 1.7 风控、审计、Debezium CDC Outbox 与云桌面预留
- **`risk_policies`**：`version (BIGSERIAL PK)`, `active (BOOLEAN)`, `spec_json (JSONB NOT NULL)`, `note`, `created_by`, `created_at`
- **`audit_events`**：核心高优先级审计索引表（全量高频明细直发 Kafka 进 ClickHouse + RustFS）
- **`outbox_events`**（Debezium Outbox Event Router 专用表，采用**同事务 `INSERT + DELETE` 零膨胀模式**，仅由 PostgreSQL `pgoutput` WAL 捕获，应用层不轮询）：
  - `id (UUID PK)`（映射为 Kafka Header `id`，供消费端幂等去重）
  - `aggregate_type (TEXT NOT NULL)`（Debezium `route.by.field`，路由至 `yuki.${aggregate_type}`，取值：`conversation.dispatch` / `memory.index` / `channel.outbound`）
  - `aggregate_id (TEXT NOT NULL)`
  - `partition_key (TEXT NOT NULL)`（Debezium `table.field.event.key`，控制 Kafka 分区有序）
  - `event_type (TEXT NOT NULL)`
  - `schema_version (INT NOT NULL DEFAULT 1)`（写入 Header `x-yuki-schema-version`）
  - `user_id (UUID)`（写入 Header `x-yuki-user-id`）
  - `trace_id (TEXT DEFAULT '')`（写入 Header `traceparent`，打通全链路追踪）
  - `payload (TEXT NOT NULL)`（UTF-8 JSON 字符串，配合 `StringConverter` 无二次转义透传 Kafka）
  - `created_at (TIMESTAMPTZ NOT NULL DEFAULT now())`
- **`debezium_heartbeat`**（推进逻辑复制槽 LSN，避免 `outbox_events` 低峰期 WAL 槽位停滞）：
  - `id (INT PK)`, `updated_at (TIMESTAMPTZ NOT NULL)`
  - 配合 PostgreSQL `max_slot_wal_keep_size=1024MB` 防止 Debezium 停机时撑爆主库磁盘。
- **`desktop_sandboxes`**（Phase 8 预留）：`id`, `user_id (UNIQUE)`, `external_id`, `template_id`, `status (cold / running / paused / destroyed)`, `dek_wrapped`, `envd_token_enc`, `traffic_token_enc`, `paused_at`, `created_at`, `updated_at`

---

## 2. ClickHouse 25.8（OLAP 遥测、成本与审计分析）

参考 `HyperLLM` 的设计，采用 `ReplacingMergeTree` + `toYYYYMM` 按月分区 + `ZSTD(1)` 压缩，并用 `archive_*` 指针关联 RustFS 原始归档文件：

### 2.1 `yuki.llm_span_log`
- **字段**：`span_id (UUID)`, `occurred_at (DateTime64(3, 'UTC') CODEC(Delta, ZSTD(1)))`, `user_id (UUID)`, `conversation_id (UUID)`, `root_run_id (UUID)`, `run_id (UUID)`, `parent_run_id (Nullable(UUID))`, `agent_role (LowCardinality(String))`, `step_no (UInt16)`, `source (LowCardinality(String))`, `provider_id (Nullable(UUID))`, `model (LowCardinality(String))`, `reasoning_effort (LowCardinality(String))`, `status_code (UInt16)`, `outcome (LowCardinality(String))`, `error_type (LowCardinality(Nullable(String)))`, `ttft_ms (UInt32 CODEC(T64, ZSTD(1)))`, `duration_ms (UInt32 CODEC(T64, ZSTD(1)))`, `input_tokens (UInt64)`, `cached_tokens (UInt64)`, `output_tokens (UInt64)`, `reasoning_tokens (UInt64)`, `cost_micros (Int64)`, `billable (UInt8)`, `archive_bucket (LowCardinality(Nullable(String)))`, `archive_key (Nullable(String))`, `archive_offset (UInt64)`, `archive_length (UInt32)`
- **引擎与排序键**：`ENGINE = ReplacingMergeTree() PARTITION BY toYYYYMM(occurred_at) ORDER BY (user_id, occurred_at, span_id)`
- **物化视图 `yuki.usage_hourly_mv`**（`SummingMergeTree`）：按 `(user_id, toStartOfHour(occurred_at), model, agent_role, source)` 预聚合请求数、Token 与 `cost_micros`。

### 2.2 `yuki.tool_call_log`
- **字段**：`tool_call_id (UUID)`, `occurred_at`, `user_id`, `conversation_id`, `root_run_id`, `run_id`, `agent_role`, `tool_name (LowCardinality(String))`, `is_ptc_child (UInt8)`, `status (LowCardinality(String))`, `review_decision (LowCardinality(String))`, `avc_rule (LowCardinality(Nullable(String)))`, `duration_ms (UInt32)`, `error_message (Nullable(String))`
- **引擎与排序键**：`ENGINE = ReplacingMergeTree() PARTITION BY toYYYYMM(occurred_at) ORDER BY (user_id, tool_name, occurred_at, tool_call_id)`

### 2.3 `yuki.audit_log`
- **字段**：`event_id (UUID)`, `occurred_at`, `user_id (Nullable(UUID))`, `actor_type (LowCardinality(String))`, `actor_id`, `category (LowCardinality(String))`, `action (LowCardinality(String))`, `severity (LowCardinality(String))`, `outcome (LowCardinality(String))`, `resource_type`, `resource_id`, `metadata_json (String CODEC(ZSTD(1)))`
- **引擎与排序键**：`ENGINE = ReplacingMergeTree() PARTITION BY toYYYYMM(occurred_at) ORDER BY (category, occurred_at, event_id)` + `TTL occurred_at + INTERVAL 90 DAY`（超期依赖 RustFS 冷归档）。

---

## 3. Elasticsearch 8（全局记忆混合检索）

所有记忆索引统一采用 **Index Alias**（写入与查询都指向 Alias，支持修改 Embedding 维度或分词器时蓝绿零停机重建）：

- **`yuki_episodic`（Alias → `yuki_episodic_v1`）**：
  - `user_id (keyword)`, `memory_id (keyword)`, `source_conversation_id (keyword)`, `tags (keyword)`, `content (text, analyzer=ik_max_word, search_analyzer=ik_smart)`, `embedding (dense_vector, cosine, indexed=true)`, `created_at (date)`
- **`yuki_summary`（Alias → `yuki_summary_v1`）**：
  - `user_id (keyword)`, `conversation_id (keyword)`, `epoch (integer)`, `chunk_id (keyword)`, `heading_path (text)`, `content (text, ik)`, `embedding (dense_vector, cosine)`, `time_from/time_to (date)`
- **`yuki_context`（Alias → `yuki_context_v1`）**：
  - `user_id (keyword)`, `conversation_id (keyword)`, `epoch (integer)`, `item_id (long)`, `item_type (keyword)`, `content (text, ik)`, `embedding (dense_vector, cosine)`, `created_at (date)`

查询端分别执行 BM25 全文检索与 kNN 向量检索（强制带 `filter: { term: { user_id } }` 租户隔离），在 `memory` 模块内用确定性 **RRF（Reciprocal Rank Fusion）** 融合排序。
