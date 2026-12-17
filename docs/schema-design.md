# Yuki 存储与 Schema 设计

本文档定义 PostgreSQL 17（OLTP 真值源与上下文原文零分词回表）、ClickHouse 25.8（OLAP 遥测/成本/审计分析）与 Neo4j 5.x（分助手双层时序知识图谱）的核心表、图模型与索引设计。

所有数据库变更均由 `backend/migrations` 下的 Flyway 脚本驱动；jOOQ 实体从真实 PostgreSQL 反向工程生成（不使用 `DDLDatabase`），充分利用 PG 原生 `jsonb`、`timestamptz`、数组与部分唯一索引。

> **主键生成约束**：全库所有 `uuid` 主键均由应用代码显式调用 `app.maltese.yuki.common.id.UuidV7.next()` 生成（RFC 9562 单调递增 UUIDv7），数据库表定义不设置 `DEFAULT gen_random_uuid()`，严禁依赖数据库自动生成主键。

---

## 1. PostgreSQL 17（OLTP 核心表）

### 1.1 账号、设备与安全
- **`user_accounts`**：
  - `id (UUIDv7 PK，应用层生成)`, `email (UNIQUE)`, `username (UNIQUE)`, `password_hash`, `display_name`, `avatar_asset_id (NULLABLE UUID)`
  - `status (active / suspended)`, `email_verified_at (TIMESTAMPTZ)`
  - `totp_secret_enc (TEXT)`, `totp_enabled (BOOLEAN DEFAULT false)`
  - `local_db_key_enc (TEXT)`（端侧加密 SQLite 密钥密文）
  - `settings_json (JSONB DEFAULT '{}')`（含 `timezone`, `locale`, `interests`, `onboarding_completed`, `proactive_enabled`）
  - `created_at`, `updated_at`, `deleted_at`
- **`admin_accounts`**：独立管理员表（与普通用户隔离），`id`, `email (UNIQUE)`, `password_hash`, `role`, `status`, `totp_secret_enc`, `created_at`, `updated_at`
- **`user_sessions`**：`id`, `user_id (FK)`, `refresh_token_hash`, `device_id`, `device_name`, `platform (ios / android / web)`, `expires_at`, `last_seen_at`, `revoked_at`, `created_at`
- **`user_devices`**：`id`, `user_id (FK)`, `device_id`, `platform`, `push_token`, `updated_at`, `created_at`；唯一约束 `(user_id, device_id)`
- **`oauth_identities`**：`id`, `user_id (FK)`, `provider`, `provider_user_id`, `provider_username`, `provider_email`, `avatar_url`, `created_at`；唯一约束 `(provider, provider_user_id)`
- **`totp_recovery_codes`**：`id`, `user_id (FK)`, `code_hash`, `used_at`, `created_at`
- **`auth_verification_codes`**：`id`, `user_id (NULLABLE FK)`, `email`, `purpose (email_verify / password_reset)`, `code_hash`, `expires_at`, `consumed_at`, `created_at`

### 1.2 多助手、消息时间线、日程与入站 Webhook
- **`assistant_templates`**：
  - `id (UUID PK)`, `name`, `avatar_url`, `bio`, `system_prompt`, `default_model_name`, `default_model_config (JSONB)`, `default_tool_config (JSONB)`, `sort_order (INT)`, `enabled (BOOLEAN)`, `created_at`, `updated_at`
- **`assistants`**：
  - `id (UUID PK)`, `user_id (FK)`, `name`, `avatar_asset_id (NULLABLE UUID)`, `bio (TEXT DEFAULT '')`, `system_prompt (TEXT DEFAULT '')`
  - `model_name (TEXT NOT NULL)`, `model_config (JSONB NOT NULL)`（含 `max_input_tokens`, `max_output_tokens`, `compact_ratio`, `reasoning_effort`, `soft_step_warn`, `hard_step_grace`, `coalesce_ms`）
  - `tool_config (JSONB NOT NULL)`（含 `tavily_enabled`, `mcp_ids`, `review_policy`）
  - `last_seq (BIGINT NOT NULL DEFAULT 0)`, `last_read_seq (BIGINT NOT NULL DEFAULT 0)`, `unread_count (INT NOT NULL DEFAULT 0)`
  - `current_epoch (INT NOT NULL DEFAULT 1)`, `core_memory_rev (BIGINT NOT NULL DEFAULT 0)`
  - `pinned (BOOLEAN DEFAULT false)`, `archived (BOOLEAN DEFAULT false)`, `last_message_at (TIMESTAMPTZ)`
  - `created_at`, `updated_at`, `deleted_at`
  - 索引：`(user_id, pinned DESC, last_message_at DESC) WHERE deleted_at IS NULL`
- **`messages`**：
  - `id (UUID PK)`, `user_id (FK)`, `assistant_id (FK -> assistants)`
  - `seq (BIGINT NOT NULL)`（同一 `assistant_id` 内唯一递增）
  - `client_msg_id (NULLABLE TEXT)`（部分唯一索引 `UNIQUE (assistant_id, client_msg_id) WHERE client_msg_id IS NOT NULL` 保障端侧重试幂等）
  - `role (user / assistant / system_event)`
  - `sender_type (user / send_message_tool / system)`
  - `run_id (NULLABLE UUID FK -> agent_runs)`, `tool_call_id (NULLABLE UUID)`
  - `content_text (TEXT)`, `parts_json (JSONB DEFAULT '[]')`（有序存储 `text`, `image`, `file`, `audio`, `web_sources`, `desktop_entry`, `context_boundary`, `approval_request`）
  - `reply_to_seq (NULLABLE BIGINT)`, `created_at`, `updated_at`
  - 索引：`(assistant_id, seq ASC)`
- **`assistant_schedules`**：
  - `id (UUID PK)`, `user_id (FK)`, `assistant_id (FK)`
  - `name`, `schedule_type (cron / once / interval)`, `cron_expr`, `interval_minutes`, `run_at (TIMESTAMPTZ)`, `timezone`
  - `prompt_payload (TEXT)`, `enabled (BOOLEAN DEFAULT true)`, `temporal_schedule_id`, `last_triggered_at`, `created_at`, `updated_at`, `deleted_at`
- **`assistant_webhooks`**：
  - `id (UUID PK)`, `user_id (FK)`, `assistant_id (FK)`
  - `name`, `description`, `token_hash (TEXT UNIQUE)`, `token_prefix (TEXT)`
  - `enabled (BOOLEAN DEFAULT true)`, `disabled_by_admin (BOOLEAN DEFAULT false)`
  - `trigger_count (BIGINT DEFAULT 0)`, `last_triggered_at`, `last_status`, `last_error`, `created_at`, `updated_at`, `deleted_at`

### 1.3 Agent 运行、L0 上下文与工具调用
- **`agent_runs`**：
  - `id (UUID PK)`, `user_id (FK)`, `assistant_id (FK)`
  - `root_run_id (UUID NOT NULL)`, `parent_run_id (NULLABLE FK -> agent_runs)`, `depth (INT NOT NULL DEFAULT 0 CHECK (depth >= 0 AND depth <= 1))`
  - `agent_role (TEXT NOT NULL DEFAULT 'main')`, `workflow_id (TEXT NOT NULL)`
  - `trigger_type (user_message / schedule / webhook / proactive / subagent)`
  - `status (running / completed / failed / cancelled / force_stopped / insufficient_credits)`
  - `step_count`, `input_tokens`, `cached_tokens`, `output_tokens`, `reasoning_tokens`, `error_json (JSONB)`
  - `started_at`, `finished_at`
- **`context_checkpoints`**：
  - `id (BIGSERIAL PK)`, `user_id`, `assistant_id (FK)`, `epoch (INT NOT NULL)`
  - `summary_text (TEXT)`, `core_baseline_snapshot (TEXT)`, `baseline_core_rev (BIGINT)`
  - `covers_until_item_id (BIGINT)`, `covers_until_seq (BIGINT)`, `token_count (INT)`, `created_at`
  - 唯一约束 `(assistant_id, epoch)`
- **`context_items`**：
  - `id (BIGSERIAL PK)`, `user_id`, `assistant_id (FK)`, `run_id (NULLABLE FK)`
  - `epoch (INT NOT NULL)`, `step_no (INT NOT NULL)`
  - `item_type (user_message / system_reminder / reasoning / assistant_message / function_call / function_call_output)`
  - `ref_message_id (NULLABLE UUID)`, `core_rev_injected (NULLABLE BIGINT)`
  - `payload (JSONB NOT NULL)`, `search_text (TEXT)`, `token_count (INT)`, `created_at`（写入侧对 `reasoning`、`system_reminder` 与回表工具自身输出强制置空 `search_text`；所有回表与 `context_grep` 查询硬编码过滤 `item_type NOT IN ('reasoning', 'system_reminder')`）
  - 索引：`(assistant_id, epoch, id ASC)`、`(assistant_id, run_id, id ASC) WHERE run_id IS NOT NULL`、部分 GIN 索引 `idx_context_items_search_trgm ON context_items USING gin (lower(search_text) gin_trgm_ops) WHERE item_type NOT IN ('reasoning', 'system_reminder') AND search_text <> ''`
- **`tool_calls`**：
  - `id (UUID PK)`（PTC 场景下为确定性 UUIDv5）
  - `user_id`, `assistant_id`, `run_id (FK)`, `epoch`, `step_no`
  - `parent_tool_call_id (NULLABLE FK -> tool_calls)`, `program_call_index (NULLABLE INT)`
  - `provider_call_id (TEXT DEFAULT '')`, `tool_name (TEXT NOT NULL)`, `arguments_json (JSONB NOT NULL)`
  - `status (running / succeeded / failed / blocked_by_reviewer / outcome_unknown)`
  - `review_decision (skipped / allow / deny / escalate_to_user)`, `review_reason (TEXT)`
  - `output_content (TEXT)`, `inspect_assets (JSONB DEFAULT '[]')`, `duration_ms (INT)`, `started_at`, `finished_at`
  - 部分唯一索引：`UNIQUE (parent_tool_call_id, program_call_index) WHERE parent_tool_call_id IS NOT NULL`
- **`agent_program_steps`**：
  - `run_id (UUID FK)`, `step_no (INT)`, `plan (JSONB)`, `result (JSONB)`
  - 主键 `(run_id, step_no)`，约束 `CHECK ((plan IS NULL) <> (result IS NULL))`

### 1.4 分助手长期热记忆（L1 Core Memory，严格按 `assistant_id` 隔离）
- **`core_memory_sections`**：`id`, `user_id`, `assistant_id (FK)`, `slug`, `title`, `description`, `sort_order`, `created_at`；唯一约束 `(assistant_id, slug)`
- **`core_memory_entries`**：`id`, `user_id`, `assistant_id (FK)`, `section_id (FK)`, `entry_key`, `content (TEXT)`, `rev (BIGINT NOT NULL)`, `updated_by (main_agent / memory_curator / user)`, `updated_at`, `deleted_at`；唯一约束 `(section_id, entry_key) WHERE deleted_at IS NULL`
- **`core_memory_revisions`**：`rev (BIGSERIAL PK)`, `user_id`, `assistant_id (FK)`, `section_slug`, `entry_key`, `op (upsert / delete)`, `value_after`, `source_run_id`, `source_step_no`, `updated_by`, `created_at`；索引 `(assistant_id, rev ASC)`

> 原旧版 `episodic_memories`、`epoch_summaries`、`epoch_summary_chunks` 表已在 `V4__drop_legacy_memory_tables.sql` 中清理退役，长期语义记忆与时间线目录统一由 Neo4j 5.x 承载。

### 1.5 助手工作区、媒体资产与 MCP 扩展
- **`workspace_nodes`**：
  - `id (UUID PK)`, `user_id (FK)`, `assistant_id (FK)`, `path`, `parent_path`, `name`, `node_type (file / directory)`
  - `mime_type`, `size_bytes`, `etag`, `version`, `storage_key`, `text_preview`, `created_at`, `updated_at`, `deleted_at`
  - 唯一约束：`UNIQUE (assistant_id, path) WHERE deleted_at IS NULL`
- **`media_assets`**：`id`, `user_id`, `storage_key`, `thumbnail_key`, `upload_id`, `part_bytes`, `mime_type`, `filename`, `size_bytes`, `width`, `height`, `sha256`, `upload_status (pending / uploaded / failed)`, `created_at`
- **`mcp_servers`**：`id`, `user_id`, `name`, `transport (http)`, `endpoint_or_cmd`, `args_json`, `headers_enc`, `has_auth (BOOLEAN)`, `enabled`, `cached_tools_json`, `created_at`, `updated_at`

### 1.6 模型目录与 TCC 不可变微美元账本
- **`model_providers`**：`id`, `name`, `protocol (openai_responses)`, `base_url`, `api_key_enc`, `key_version`, `weight`, `priority`, `enabled`, `rpm_limit`, `tpm_limit`, `created_at`, `updated_at`
- **`model_prices`**：`id`, `model_name`, `input_micros_per_1m`, `cached_input_micros_per_1m`, `output_micros_per_1m`, `effective_from`, `created_at`
- **`credit_accounts`**：`user_id (UUID PK)`, `balance_usd_micros (BIGINT NOT NULL DEFAULT 0)`, `reserved_usd_micros (BIGINT NOT NULL DEFAULT 0)`, `status (active / frozen)`, `frozen_reason`, `frozen_at`, `updated_at`
  - 约束：`CHECK (reserved_usd_micros >= 0 AND balance_usd_micros >= reserved_usd_micros)`
- **`credit_reservations`**（TCC 预扣单）：`id`, `user_id (FK)`, `assistant_id (NULLABLE UUID)`, `idempotency_key (UNIQUE)`, `run_id`, `source_type (llm / sandbox / search)`, `reserved_usd_micros`, `settled_usd_micros`, `status (reserved / settled / released / expired)`, `expires_at`, `created_at`, `updated_at`
- **`credit_ledger`**（不可变账本流水）：`id (BIGSERIAL PK)`, `user_id (FK)`, `assistant_id (NULLABLE UUID)`, `reservation_id`, `idempotency_key (UNIQUE)`, `kind (grant / usage / adjustment / reversal)`, `source_type (llm / sandbox / search / adjustment)`, `product_key`, `reason`, `reference_type`, `reference_id`, `reverses_entry_id`, `billable (BOOLEAN)`, `delta_usd_micros (BIGINT NOT NULL)`, `balance_after_usd_micros (BIGINT NOT NULL)`, `usage_lines_json (JSONB)`, `created_at`

### 1.7 风控、审计、Debezium CDC Outbox 与云桌面预留
- **`risk_policies`**：`version (BIGSERIAL PK)`, `active (BOOLEAN)`, `spec_json (JSONB NOT NULL)`, `note`, `created_by`, `created_at`
- **`tool_approvals`**（高危敏感操作用户气泡审批单，冻结参数哈希防掉包）：
  - `id (UUID PK)`, `user_id (FK)`, `assistant_id (FK)`, `run_id (FK -> agent_runs)`, `tool_call_id (FK -> tool_calls)`
  - `tool_name (TEXT NOT NULL)`, `arguments_json (JSONB NOT NULL)`, `arguments_sha256 (TEXT NOT NULL)`
  - `risk_level (low / medium / high / critical)`, `user_summary (TEXT NOT NULL)`, `reason (TEXT DEFAULT '')`
  - `status (pending / approved / rejected / expired)`, `decided_note (TEXT DEFAULT '')`, `decided_at (TIMESTAMPTZ)`, `expires_at (TIMESTAMPTZ NOT NULL)`, `created_at`
  - 索引：`(user_id, assistant_id, status, created_at DESC)` 与 `(status, expires_at ASC) WHERE status = 'pending'`
- **`audit_events`**：核心高优先级审计索引表（全量高频明细直发 Kafka 进 ClickHouse + RustFS）
- **`outbox_events`**（Debezium Outbox Event Router 专用表，采用**同事务 `INSERT + DELETE` 零膨胀模式**，仅由 PostgreSQL `pgoutput` WAL 捕获，应用层不轮询）：
  - `id (UUID PK)`, `aggregate_type (assistant.dispatch / push.outbound)`, `aggregate_id`, `partition_key`, `event_type`, `schema_version`, `user_id`, `trace_id`, `payload (TEXT NOT NULL)`, `created_at`
- **`debezium_heartbeat`**：`id (INT PK)`, `updated_at (TIMESTAMPTZ)`（配合 `max_slot_wal_keep_size=1024MB` 防止复制槽撑爆磁盘）
- **`desktop_sandboxes`**（Phase 8 启用）：`id`, `user_id (FK)`, `assistant_id (UNIQUE FK)`, `external_id`, `template_id`, `status (cold / creating / initializing / running / pausing / paused / resuming / destroying / destroyed / failed)`, `error_message`, `dek_wrapped`, `envd_token_enc`, `traffic_token_enc`, `last_started_at`, `paused_at`, `last_backup_at`, `created_at`, `updated_at`

---

## 2. ClickHouse 25.8（OLAP 遥测、成本与审计分析）

采用 `ReplacingMergeTree` + `toYYYYMM` 按月分区 + `ZSTD(1)` 压缩，并通过 `archive_*` 指针关联 RustFS 脱敏归档：

- **`yuki.llm_span_log`**：按 `(user_id, occurred_at, span_id)` 排序，记录 `assistant_id`、`root_run_id`、`run_id`、`parent_run_id`、`agent_role`、`step_no`、`source`、`provider_id`、`model`、`reasoning_effort`、`ttft_ms`、`duration_ms`、`input/cached/output/reasoning_tokens`、`cost_micros`、`billable` 及 `archive_bucket/key/offset/length`。
  - 物化视图 **`yuki.usage_hourly_mv`**（`SummingMergeTree`）：按 `(user_id, assistant_id, toStartOfHour(occurred_at), model, source)` 预聚合请求量、Token 与成本，支撑月度消费热力图与管理后台总览。
- **`yuki.tool_call_log`**：按 `(user_id, tool_name, occurred_at, tool_call_id)` 排序，记录工具名、是否 PTC 子调用、状态、审核结论、AVC 规则与耗时。
- **`yuki.audit_log`**：按 `(category, occurred_at, event_id)` 排序 + `TTL occurred_at + INTERVAL 90 DAY`。

---

## 3. Neo4j 5.x（分助手双层时序知识图谱）

所有图节点与关系强制携带 `user_id` 与 `assistant_id` 隔离，由主助手自主通过工具读写（Sub-Agent 仅只读），不依赖任何词典分词器：

- **`:Entity` 节点**：`id (UUIDv7)`, `user_id`, `assistant_id`, `name`, `normalized_name`, `entity_type`, `aliases (STRING[])`, `search_aliases (STRING[]，后端自动派生无声调拼音/规范别名)`, `identifiers (STRING[])`, `summary`, `embedding (FLOAT[])`, `created_at`, `updated_at`
- **`:RELATES_TO` 双时态事实边**：`id (UUIDv7)`, `user_id`, `assistant_id`, `predicate`, `fact`, `embedding (FLOAT[])`, `valid_at`, `invalid_at`, `created_at`, `expired_at`, `invalidation_reason`, `source_run_id`, `source_epoch`, `source_item_id`
- **`:Episode` 时间线节点**：`id (UUIDv7)`, `user_id`, `assistant_id`, `title`, `summary`, `embedding (FLOAT[])`, `started_at`, `ended_at`, `epoch`, `start_item_id`, `end_item_id`, `start_seq`, `end_seq`, `run_ids (STRING[])`
  - 边：`(:Episode)-[:NEXT]->(:Episode)`（同助手时间线串联）、`(:Episode)-[:MENTIONS]->(:Entity)`（话题与实体关联）
- **核心索引**：
  - Range / 唯一索引：`:Entity(assistant_id, normalized_name)`、`:Entity(assistant_id, id)`、`:Episode(assistant_id, ended_at)`、`:Episode(assistant_id, id)`
  - 原生 HNSW 向量索引（cosine）：`:Entity(embedding)`、`:RELATES_TO(embedding)`、`:Episode(embedding)`

---

## 4. V2–V4 增量迁移扩展

### V2（`V2__admin_providers_models_settings.sql`）
- **`model_providers` 扩展**：新增 `category ('llm'|'search')`、`protocol` 支持 `tavily`、`api_key_hint`、`extra_config (jsonb)`、`is_default`（按 `category` 唯一局部索引），并初始化默认 `OpenAI` 与 `Tavily` 记录（未配置密钥前不参与线上路由）。
- **`provider_models`**：服务商下挂载的可用模型目录（`provider_id`, `model_id`, `display_name`, `model_type ('chat'|'embedding')`, `max_input_tokens`, `max_output_tokens`, `embedding_dimensions`, `supports_reasoning`, `supports_vision`, `default_reasoning_effort`, `is_default`, `enabled`, `sort_order`）。
- **`system_settings`**：键值化 JSONB 全局运行时参数表（默认对话/审核/压缩/向量模型与思考深度、上下文容量与压缩比例、长对话步数保护、连续消息合并窗口），由 Redis Pub/Sub 广播触发 `api` 与 `worker` Caffeine 缓存热失效。
- **`admin_accounts` 扩展 + `admin_sessions` + `admin_totp_recovery_codes`**：支持管理员 TOTP 两步验证（待确认密钥 + 正式密钥 + 8 枚一次性恢复码哈希）与多端活跃会话追踪及强制下线。

### V3（`V3__context_retrieval_indexes.sql`）
- 启用 `pg_trgm` 扩展；清洗存量 `reasoning` 与 `system_reminder` 记录的 `search_text`；新增 `idx_context_items_run_id (assistant_id, run_id, id ASC)` 与部分 GIN 索引 `idx_context_items_search_trgm`。

### V4（`V4__drop_legacy_memory_tables.sql`）
- 删除已退役的 `epoch_summary_chunks`、`epoch_summaries`、`episodic_memories` 表，并从 `system_settings` 清理 `curatorModel`、`curatorReasoningEffort`、`summaryModel`、`summaryReasoningEffort`。
