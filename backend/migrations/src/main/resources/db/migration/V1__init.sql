-- Yuki V1 initial PostgreSQL 17+ schema.
-- Compatible with PostgreSQL 17+ (uses built-in gen_random_uuid() as fallback default;
-- application code may supply time-ordered UUIDv7 or deterministic UUIDv5 values).

CREATE EXTENSION IF NOT EXISTS pg_trgm;

-- =============================================================================
-- 1. Accounts & Authentication
-- =============================================================================

CREATE TABLE user_accounts (
    id            uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    email         text NOT NULL UNIQUE,
    password_hash text NOT NULL,
    display_name  text NOT NULL DEFAULT '',
    timezone      text NOT NULL DEFAULT 'Asia/Shanghai',
    status        text NOT NULL DEFAULT 'active'
        CHECK (status IN ('active', 'suspended')),
    settings_json jsonb NOT NULL DEFAULT '{}'::jsonb,
    created_at    timestamptz NOT NULL DEFAULT now(),
    updated_at    timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE admin_accounts (
    id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    email           text NOT NULL UNIQUE,
    password_hash   text NOT NULL,
    display_name    text NOT NULL DEFAULT '',
    role            text NOT NULL DEFAULT 'admin'
        CHECK (role IN ('super_admin', 'admin', 'auditor')),
    status          text NOT NULL DEFAULT 'active'
        CHECK (status IN ('active', 'suspended')),
    totp_secret_enc text,
    created_at      timestamptz NOT NULL DEFAULT now(),
    updated_at      timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE user_sessions (
    id                 uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id            uuid NOT NULL REFERENCES user_accounts(id) ON DELETE CASCADE,
    refresh_token_hash text NOT NULL UNIQUE,
    device_info        text NOT NULL DEFAULT '',
    expires_at         timestamptz NOT NULL,
    revoked_at         timestamptz,
    created_at         timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX idx_user_sessions_user_active
    ON user_sessions (user_id, expires_at DESC)
    WHERE revoked_at IS NULL;

CREATE TABLE oauth_identities (
    id               uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id          uuid NOT NULL REFERENCES user_accounts(id) ON DELETE CASCADE,
    provider         text NOT NULL,
    provider_user_id text NOT NULL,
    email            text NOT NULL DEFAULT '',
    created_at       timestamptz NOT NULL DEFAULT now(),
    UNIQUE (provider, provider_user_id)
);

CREATE INDEX idx_oauth_identities_user ON oauth_identities (user_id);

-- =============================================================================
-- 2. Agent Profiles, Folders, Conversations, Messages & Schedules
-- =============================================================================

CREATE TABLE agent_profiles (
    id                   uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id              uuid REFERENCES user_accounts(id) ON DELETE CASCADE,
    slug                 text NOT NULL,
    display_name         text NOT NULL,
    description          text NOT NULL DEFAULT '',
    system_prompt        text NOT NULL DEFAULT '',
    model_name           text NOT NULL DEFAULT '',
    reasoning_effort     text NOT NULL DEFAULT 'medium'
        CHECK (reasoning_effort IN ('none', 'low', 'medium', 'high', 'xhigh', 'max')),
    allowed_tools        jsonb NOT NULL DEFAULT '[]'::jsonb,
    max_steps            int NOT NULL DEFAULT 100 CHECK (max_steps > 0),
    can_write_workspace  boolean NOT NULL DEFAULT true,
    max_delegation_depth int NOT NULL DEFAULT 0 CHECK (max_delegation_depth >= 0 AND max_delegation_depth <= 2),
    created_at           timestamptz NOT NULL DEFAULT now(),
    updated_at           timestamptz NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX idx_agent_profiles_builtin_slug
    ON agent_profiles (slug)
    WHERE user_id IS NULL;

CREATE UNIQUE INDEX idx_agent_profiles_user_slug
    ON agent_profiles (user_id, slug)
    WHERE user_id IS NOT NULL;

CREATE TABLE folders (
    id         uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id    uuid NOT NULL REFERENCES user_accounts(id) ON DELETE CASCADE,
    name       text NOT NULL,
    icon       text NOT NULL DEFAULT '',
    sort_order int NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    deleted_at timestamptz
);

CREATE INDEX idx_folders_user_active
    ON folders (user_id, sort_order ASC, created_at ASC)
    WHERE deleted_at IS NULL;

CREATE TABLE conversations (
    id                       uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id                  uuid NOT NULL REFERENCES user_accounts(id) ON DELETE CASCADE,
    folder_id                uuid REFERENCES folders(id) ON DELETE SET NULL,
    title                    text NOT NULL DEFAULT 'New Conversation',
    default_agent_profile_id uuid REFERENCES agent_profiles(id) ON DELETE SET NULL,
    model_name               text NOT NULL DEFAULT 'gpt-5.2',
    reasoning_effort         text NOT NULL DEFAULT 'medium'
        CHECK (reasoning_effort IN ('none', 'low', 'medium', 'high', 'xhigh', 'max')),
    model_config             jsonb NOT NULL DEFAULT '{}'::jsonb,
    current_epoch            int NOT NULL DEFAULT 1 CHECK (current_epoch > 0),
    last_injected_core_rev   bigint NOT NULL DEFAULT 0 CHECK (last_injected_core_rev >= 0),
    last_seq                 bigint NOT NULL DEFAULT 0 CHECK (last_seq >= 0),
    pinned                   boolean NOT NULL DEFAULT false,
    archived_at              timestamptz,
    created_at               timestamptz NOT NULL DEFAULT now(),
    updated_at               timestamptz NOT NULL DEFAULT now(),
    deleted_at               timestamptz
);

CREATE INDEX idx_conversations_user_recent
    ON conversations (user_id, pinned DESC, updated_at DESC)
    WHERE deleted_at IS NULL;

CREATE INDEX idx_conversations_folder
    ON conversations (user_id, folder_id, updated_at DESC)
    WHERE deleted_at IS NULL;

CREATE TABLE agent_runs (
    id               uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id          uuid NOT NULL REFERENCES user_accounts(id) ON DELETE CASCADE,
    conversation_id  uuid NOT NULL REFERENCES conversations(id) ON DELETE CASCADE,
    root_run_id      uuid NOT NULL,
    parent_run_id    uuid REFERENCES agent_runs(id) ON DELETE SET NULL,
    depth            int NOT NULL DEFAULT 0 CHECK (depth >= 0),
    agent_role       text NOT NULL DEFAULT 'main',
    workflow_id      text NOT NULL,
    trigger_type     text NOT NULL
        CHECK (trigger_type IN ('user_message', 'schedule', 'webhook', 'subagent')),
    status           text NOT NULL DEFAULT 'running'
        CHECK (status IN ('running', 'completed', 'failed', 'cancelled', 'force_stopped', 'insufficient_credits')),
    step_count       int NOT NULL DEFAULT 0 CHECK (step_count >= 0),
    input_tokens     bigint NOT NULL DEFAULT 0 CHECK (input_tokens >= 0),
    cached_tokens    bigint NOT NULL DEFAULT 0 CHECK (cached_tokens >= 0),
    output_tokens    bigint NOT NULL DEFAULT 0 CHECK (output_tokens >= 0),
    reasoning_tokens bigint NOT NULL DEFAULT 0 CHECK (reasoning_tokens >= 0),
    error_json       jsonb,
    started_at       timestamptz NOT NULL DEFAULT now(),
    finished_at      timestamptz
);

CREATE INDEX idx_agent_runs_conversation ON agent_runs (conversation_id, started_at DESC);
CREATE INDEX idx_agent_runs_root ON agent_runs (root_run_id, depth ASC, started_at ASC);
CREATE INDEX idx_agent_runs_status ON agent_runs (status, started_at DESC);

CREATE TABLE messages (
    id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id         uuid NOT NULL REFERENCES user_accounts(id) ON DELETE CASCADE,
    conversation_id uuid NOT NULL REFERENCES conversations(id) ON DELETE CASCADE,
    run_id          uuid REFERENCES agent_runs(id) ON DELETE SET NULL,
    seq             bigint NOT NULL CHECK (seq > 0),
    role            text NOT NULL CHECK (role IN ('user', 'assistant', 'system')),
    content_text    text NOT NULL DEFAULT '',
    parts_json      jsonb NOT NULL DEFAULT '[]'::jsonb,
    created_at      timestamptz NOT NULL DEFAULT now(),
    UNIQUE (conversation_id, seq)
);

CREATE INDEX idx_messages_conversation_seq ON messages (conversation_id, seq ASC);

CREATE TABLE channel_bindings (
    id                uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id           uuid NOT NULL REFERENCES user_accounts(id) ON DELETE CASCADE,
    channel_type      text NOT NULL CHECK (channel_type IN ('telegram', 'discord')),
    name              text NOT NULL,
    credentials_enc   text NOT NULL,
    key_version       text NOT NULL DEFAULT 'v1',
    default_target_id text NOT NULL,
    enabled           boolean NOT NULL DEFAULT true,
    created_at        timestamptz NOT NULL DEFAULT now(),
    updated_at        timestamptz NOT NULL DEFAULT now(),
    deleted_at        timestamptz
);

CREATE INDEX idx_channel_bindings_user
    ON channel_bindings (user_id, channel_type)
    WHERE deleted_at IS NULL;

CREATE TABLE schedules (
    id                        uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id                   uuid NOT NULL REFERENCES user_accounts(id) ON DELETE CASCADE,
    name                      text NOT NULL,
    prompt_payload            text NOT NULL,
    schedule_kind             text NOT NULL CHECK (schedule_kind IN ('cron', 'interval', 'once')),
    cron_expr                 text,
    interval_seconds          int CHECK (interval_seconds IS NULL OR interval_seconds > 0),
    timezone                  text NOT NULL DEFAULT 'Asia/Shanghai',
    target_mode               text NOT NULL DEFAULT 'new_conversation'
        CHECK (target_mode IN ('new_conversation', 'fixed_conversation')),
    target_folder_id          uuid REFERENCES folders(id) ON DELETE SET NULL,
    target_conversation_id    uuid REFERENCES conversations(id) ON DELETE SET NULL,
    notify_channel_binding_id uuid REFERENCES channel_bindings(id) ON DELETE SET NULL,
    enabled                   boolean NOT NULL DEFAULT true,
    temporal_schedule_id      text,
    last_triggered_at         timestamptz,
    next_trigger_at           timestamptz,
    created_at                timestamptz NOT NULL DEFAULT now(),
    updated_at                timestamptz NOT NULL DEFAULT now(),
    deleted_at                timestamptz
);

CREATE INDEX idx_schedules_user_active
    ON schedules (user_id, next_trigger_at ASC)
    WHERE deleted_at IS NULL;

-- =============================================================================
-- 3. L0 Context Window, Tool Calls & PTC Journal
-- =============================================================================

CREATE TABLE context_checkpoints (
    id                     bigserial PRIMARY KEY,
    user_id                uuid NOT NULL REFERENCES user_accounts(id) ON DELETE CASCADE,
    conversation_id        uuid NOT NULL REFERENCES conversations(id) ON DELETE CASCADE,
    epoch                  int NOT NULL CHECK (epoch > 0),
    summary_text           text NOT NULL,
    core_baseline_snapshot text NOT NULL DEFAULT '',
    baseline_core_rev      bigint NOT NULL DEFAULT 0,
    covers_until_item_id   bigint NOT NULL DEFAULT 0,
    covers_until_seq       bigint NOT NULL DEFAULT 0,
    token_count            int NOT NULL DEFAULT 0 CHECK (token_count >= 0),
    created_at             timestamptz NOT NULL DEFAULT now(),
    UNIQUE (conversation_id, epoch)
);

CREATE TABLE context_items (
    id                bigserial PRIMARY KEY,
    user_id           uuid NOT NULL REFERENCES user_accounts(id) ON DELETE CASCADE,
    conversation_id   uuid NOT NULL REFERENCES conversations(id) ON DELETE CASCADE,
    run_id            uuid REFERENCES agent_runs(id) ON DELETE SET NULL,
    epoch             int NOT NULL CHECK (epoch > 0),
    step_no           int NOT NULL CHECK (step_no >= 0),
    item_type         text NOT NULL
        CHECK (item_type IN (
            'user_message',
            'system_reminder',
            'reasoning',
            'assistant_message',
            'function_call',
            'function_call_output'
        )),
    ref_message_id    uuid REFERENCES messages(id) ON DELETE SET NULL,
    core_rev_injected bigint,
    payload           jsonb NOT NULL,
    search_text       text NOT NULL DEFAULT '',
    token_count       int NOT NULL DEFAULT 0 CHECK (token_count >= 0),
    created_at        timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX idx_context_items_conv_epoch ON context_items (conversation_id, epoch, id ASC);

CREATE TABLE tool_calls (
    id                  uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id             uuid NOT NULL REFERENCES user_accounts(id) ON DELETE CASCADE,
    conversation_id     uuid NOT NULL REFERENCES conversations(id) ON DELETE CASCADE,
    run_id              uuid NOT NULL REFERENCES agent_runs(id) ON DELETE CASCADE,
    epoch               int NOT NULL CHECK (epoch > 0),
    step_no             int NOT NULL CHECK (step_no >= 0),
    parent_tool_call_id uuid REFERENCES tool_calls(id) ON DELETE CASCADE,
    program_call_index  int,
    provider_call_id    text NOT NULL DEFAULT '',
    tool_name           text NOT NULL,
    arguments_json      jsonb NOT NULL DEFAULT '{}'::jsonb,
    status              text NOT NULL DEFAULT 'running'
        CHECK (status IN ('running', 'succeeded', 'failed', 'blocked_by_reviewer', 'outcome_unknown')),
    review_decision     text NOT NULL DEFAULT 'skipped'
        CHECK (review_decision IN ('skipped', 'allow', 'deny')),
    review_reason       text NOT NULL DEFAULT '',
    output_content      text NOT NULL DEFAULT '',
    inspect_assets      jsonb NOT NULL DEFAULT '[]'::jsonb,
    duration_ms         int NOT NULL DEFAULT 0 CHECK (duration_ms >= 0),
    started_at          timestamptz NOT NULL DEFAULT now(),
    finished_at         timestamptz,
    CONSTRAINT tool_calls_program_child_check CHECK (
        (parent_tool_call_id IS NULL AND program_call_index IS NULL) OR
        (parent_tool_call_id IS NOT NULL AND program_call_index IS NOT NULL AND program_call_index > 0 AND provider_call_id = '')
    )
);

CREATE UNIQUE INDEX idx_tool_calls_program_child
    ON tool_calls (parent_tool_call_id, program_call_index)
    WHERE parent_tool_call_id IS NOT NULL;

CREATE INDEX idx_tool_calls_run_step ON tool_calls (run_id, step_no ASC, started_at ASC);

CREATE TABLE agent_program_steps (
    run_id  uuid NOT NULL REFERENCES agent_runs(id) ON DELETE CASCADE,
    step_no int NOT NULL CHECK (step_no > 0),
    plan    jsonb,
    result  jsonb,
    PRIMARY KEY (run_id, step_no),
    CHECK ((plan IS NULL) <> (result IS NULL))
);

-- =============================================================================
-- 4. User-Global Memory (L1 Core / L2 Episodic / L3 Cross-Conversation Summary)
-- =============================================================================

CREATE TABLE core_memory_sections (
    id          uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id     uuid NOT NULL REFERENCES user_accounts(id) ON DELETE CASCADE,
    slug        text NOT NULL,
    title       text NOT NULL,
    description text NOT NULL DEFAULT '',
    sort_order  int NOT NULL DEFAULT 0,
    created_at  timestamptz NOT NULL DEFAULT now(),
    UNIQUE (user_id, slug)
);

CREATE TABLE core_memory_entries (
    id         uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id    uuid NOT NULL REFERENCES user_accounts(id) ON DELETE CASCADE,
    section_id uuid NOT NULL REFERENCES core_memory_sections(id) ON DELETE CASCADE,
    entry_key  text NOT NULL,
    value      text NOT NULL,
    rev        bigint NOT NULL CHECK (rev > 0),
    updated_by text NOT NULL
        CHECK (updated_by IN ('main_agent', 'memory_curator', 'user', 'workspace_sync')),
    updated_at timestamptz NOT NULL DEFAULT now(),
    deleted_at timestamptz
);

CREATE UNIQUE INDEX idx_core_memory_entries_active_key
    ON core_memory_entries (section_id, entry_key)
    WHERE deleted_at IS NULL;

CREATE INDEX idx_core_memory_entries_user ON core_memory_entries (user_id) WHERE deleted_at IS NULL;

CREATE TABLE core_memory_revisions (
    rev           bigserial PRIMARY KEY,
    user_id       uuid NOT NULL REFERENCES user_accounts(id) ON DELETE CASCADE,
    section_slug  text NOT NULL,
    entry_key     text NOT NULL,
    op            text NOT NULL CHECK (op IN ('upsert', 'delete')),
    value_after   text NOT NULL DEFAULT '',
    source_run_id uuid REFERENCES agent_runs(id) ON DELETE SET NULL,
    source_step_no int,
    updated_by    text NOT NULL
        CHECK (updated_by IN ('main_agent', 'memory_curator', 'user', 'workspace_sync')),
    created_at    timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX idx_core_memory_revisions_user_rev ON core_memory_revisions (user_id, rev ASC);

CREATE TABLE episodic_memories (
    id                     uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id                uuid NOT NULL REFERENCES user_accounts(id) ON DELETE CASCADE,
    source_conversation_id uuid REFERENCES conversations(id) ON DELETE SET NULL,
    source_run_id          uuid REFERENCES agent_runs(id) ON DELETE SET NULL,
    content                text NOT NULL,
    tags                   text[] NOT NULL DEFAULT '{}'::text[],
    importance             smallint NOT NULL DEFAULT 3 CHECK (importance BETWEEN 1 AND 5),
    supersedes_id          uuid REFERENCES episodic_memories(id) ON DELETE SET NULL,
    invalidated_at         timestamptz,
    created_at             timestamptz NOT NULL DEFAULT now(),
    updated_at             timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX idx_episodic_memories_user_active
    ON episodic_memories (user_id, created_at DESC)
    WHERE invalidated_at IS NULL;

CREATE INDEX idx_episodic_memories_tags
    ON episodic_memories USING gin (tags)
    WHERE invalidated_at IS NULL;

CREATE TABLE epoch_summaries (
    id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id         uuid NOT NULL REFERENCES user_accounts(id) ON DELETE CASCADE,
    conversation_id uuid NOT NULL REFERENCES conversations(id) ON DELETE CASCADE,
    epoch           int NOT NULL CHECK (epoch > 0),
    status          text NOT NULL DEFAULT 'pending'
        CHECK (status IN ('pending', 'running', 'ready', 'failed', 'cancelled')),
    summary_md      text NOT NULL DEFAULT '',
    summary_text    text NOT NULL DEFAULT '',
    lang            text NOT NULL DEFAULT 'zh',
    source_tokens   int NOT NULL DEFAULT 0 CHECK (source_tokens >= 0),
    summary_tokens  int NOT NULL DEFAULT 0 CHECK (summary_tokens >= 0),
    model           text NOT NULL DEFAULT '',
    attempts        int NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    error_message   text NOT NULL DEFAULT '',
    time_from       timestamptz,
    time_to         timestamptz,
    finished_at     timestamptz,
    indexed_at      timestamptz,
    created_at      timestamptz NOT NULL DEFAULT now(),
    updated_at      timestamptz NOT NULL DEFAULT now(),
    UNIQUE (conversation_id, epoch)
);

CREATE INDEX idx_epoch_summaries_pending
    ON epoch_summaries (status, created_at ASC)
    WHERE status IN ('pending', 'failed');

CREATE TABLE epoch_summary_chunks (
    id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    summary_id      uuid NOT NULL REFERENCES epoch_summaries(id) ON DELETE CASCADE,
    user_id         uuid NOT NULL REFERENCES user_accounts(id) ON DELETE CASCADE,
    conversation_id uuid NOT NULL REFERENCES conversations(id) ON DELETE CASCADE,
    epoch           int NOT NULL CHECK (epoch > 0),
    chunk_index     int NOT NULL CHECK (chunk_index >= 0),
    heading_path    text NOT NULL DEFAULT '',
    content_md      text NOT NULL,
    content_text    text NOT NULL,
    token_count     int NOT NULL DEFAULT 0 CHECK (token_count >= 0),
    lang            text NOT NULL DEFAULT 'zh',
    created_at      timestamptz NOT NULL DEFAULT now(),
    UNIQUE (summary_id, chunk_index)
);

CREATE INDEX idx_epoch_summary_chunks_user ON epoch_summary_chunks (user_id, conversation_id, epoch);

-- =============================================================================
-- 5. Managed Workspace File Tree, Media Assets & MCP Servers
-- =============================================================================

CREATE TABLE workspace_nodes (
    id           uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id      uuid NOT NULL REFERENCES user_accounts(id) ON DELETE CASCADE,
    path         text NOT NULL,
    parent_path  text NOT NULL DEFAULT '',
    name         text NOT NULL,
    node_type    text NOT NULL CHECK (node_type IN ('file', 'directory')),
    mime_type    text NOT NULL DEFAULT 'application/octet-stream',
    size_bytes   bigint NOT NULL DEFAULT 0 CHECK (size_bytes >= 0),
    etag         text NOT NULL DEFAULT '',
    version      bigint NOT NULL DEFAULT 1 CHECK (version > 0),
    storage_key  text NOT NULL DEFAULT '',
    text_preview text NOT NULL DEFAULT '',
    created_at   timestamptz NOT NULL DEFAULT now(),
    updated_at   timestamptz NOT NULL DEFAULT now(),
    deleted_at   timestamptz
);

CREATE UNIQUE INDEX idx_workspace_nodes_user_path_active
    ON workspace_nodes (user_id, path)
    WHERE deleted_at IS NULL;

CREATE INDEX idx_workspace_nodes_user_parent_active
    ON workspace_nodes (user_id, parent_path, node_type, name)
    WHERE deleted_at IS NULL;

CREATE TABLE media_assets (
    id            uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id       uuid NOT NULL REFERENCES user_accounts(id) ON DELETE CASCADE,
    storage_key   text NOT NULL UNIQUE,
    mime_type     text NOT NULL,
    filename      text NOT NULL,
    size_bytes    bigint NOT NULL DEFAULT 0 CHECK (size_bytes >= 0),
    sha256        text NOT NULL DEFAULT '',
    upload_status text NOT NULL DEFAULT 'pending'
        CHECK (upload_status IN ('pending', 'ready', 'failed', 'deleted')),
    created_at    timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX idx_media_assets_user ON media_assets (user_id, created_at DESC);

CREATE TABLE mcp_servers (
    id                uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id           uuid NOT NULL REFERENCES user_accounts(id) ON DELETE CASCADE,
    name              text NOT NULL,
    transport_url     text NOT NULL,
    headers_enc       text NOT NULL DEFAULT '',
    key_version       text NOT NULL DEFAULT 'v1',
    enabled           boolean NOT NULL DEFAULT true,
    cached_tools_json jsonb NOT NULL DEFAULT '[]'::jsonb,
    created_at        timestamptz NOT NULL DEFAULT now(),
    updated_at        timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX idx_mcp_servers_user ON mcp_servers (user_id, enabled);

-- =============================================================================
-- 6. Model Catalog & TCC Micro-USD Credit Ledger
-- =============================================================================

CREATE TABLE model_providers (
    id          uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    name        text NOT NULL UNIQUE,
    protocol    text NOT NULL DEFAULT 'openai_responses'
        CHECK (protocol IN ('openai_responses')),
    base_url    text NOT NULL,
    api_key_enc text NOT NULL,
    key_version text NOT NULL DEFAULT 'v1',
    weight      int NOT NULL DEFAULT 100 CHECK (weight > 0),
    priority    int NOT NULL DEFAULT 100,
    enabled     boolean NOT NULL DEFAULT true,
    rpm_limit   int NOT NULL DEFAULT 0 CHECK (rpm_limit >= 0),
    tpm_limit   bigint NOT NULL DEFAULT 0 CHECK (tpm_limit >= 0),
    created_at  timestamptz NOT NULL DEFAULT now(),
    updated_at  timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE model_prices (
    id                        uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    model_name                text NOT NULL,
    input_micros_per_1m       bigint NOT NULL CHECK (input_micros_per_1m >= 0),
    cached_input_micros_per_1m bigint NOT NULL CHECK (cached_input_micros_per_1m >= 0),
    output_micros_per_1m      bigint NOT NULL CHECK (output_micros_per_1m >= 0),
    effective_from            timestamptz NOT NULL DEFAULT now(),
    created_at                timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX idx_model_prices_model_effective
    ON model_prices (model_name, effective_from DESC);

CREATE TABLE credit_accounts (
    user_id         uuid PRIMARY KEY REFERENCES user_accounts(id) ON DELETE CASCADE,
    balance_micros  bigint NOT NULL DEFAULT 0,
    reserved_micros bigint NOT NULL DEFAULT 0,
    frozen          boolean NOT NULL DEFAULT false,
    updated_at      timestamptz NOT NULL DEFAULT now(),
    CHECK (reserved_micros >= 0 AND balance_micros >= reserved_micros)
);

CREATE TABLE credit_reservations (
    id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id         uuid NOT NULL REFERENCES credit_accounts(user_id) ON DELETE CASCADE,
    idempotency_key text NOT NULL UNIQUE,
    run_id          uuid REFERENCES agent_runs(id) ON DELETE SET NULL,
    source          text NOT NULL CHECK (source IN ('chat', 'search', 'sandbox')),
    reserved_micros bigint NOT NULL CHECK (reserved_micros > 0),
    settled_micros  bigint CHECK (settled_micros IS NULL OR settled_micros >= 0),
    status          text NOT NULL DEFAULT 'reserved'
        CHECK (status IN ('reserved', 'settled', 'released', 'expired')),
    expires_at      timestamptz NOT NULL,
    created_at      timestamptz NOT NULL DEFAULT now(),
    updated_at      timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX idx_credit_reservations_expiring
    ON credit_reservations (expires_at ASC)
    WHERE status = 'reserved';

CREATE TABLE credit_ledger (
    id                  uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id             uuid NOT NULL REFERENCES credit_accounts(user_id) ON DELETE CASCADE,
    reservation_id      uuid REFERENCES credit_reservations(id) ON DELETE SET NULL,
    idempotency_key     text NOT NULL UNIQUE,
    category            text NOT NULL CHECK (category IN ('llm', 'search', 'sandbox', 'adjustment')),
    source              text NOT NULL CHECK (source IN ('chat', 'compact', 'reviewer', 'curator', 'admin', 'search', 'sandbox')),
    billable            boolean NOT NULL DEFAULT true,
    delta_micros        bigint NOT NULL,
    balance_after_micros bigint NOT NULL,
    metadata_json       jsonb NOT NULL DEFAULT '{}'::jsonb,
    occurred_at         timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX idx_credit_ledger_user_occurred ON credit_ledger (user_id, occurred_at DESC);

-- =============================================================================
-- 7. Risk Policy, Audit, Debezium CDC Outbox & Cloud Desktop Placeholder
-- =============================================================================

CREATE TABLE risk_policies (
    version    bigserial PRIMARY KEY,
    active     boolean NOT NULL DEFAULT false,
    spec_json  jsonb NOT NULL,
    note       text NOT NULL DEFAULT '',
    created_by uuid REFERENCES admin_accounts(id) ON DELETE SET NULL,
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX idx_risk_policies_single_active
    ON risk_policies (active)
    WHERE active = true;

CREATE TABLE audit_events (
    id            uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id       uuid REFERENCES user_accounts(id) ON DELETE SET NULL,
    actor_type    text NOT NULL,
    actor_id      text NOT NULL DEFAULT '',
    category      text NOT NULL,
    action        text NOT NULL,
    severity      text NOT NULL CHECK (severity IN ('info', 'low', 'medium', 'high', 'critical')),
    outcome       text NOT NULL CHECK (outcome IN ('success', 'denied', 'error')),
    resource_type text NOT NULL DEFAULT '',
    resource_id   text NOT NULL DEFAULT '',
    metadata_json jsonb NOT NULL DEFAULT '{}'::jsonb,
    occurred_at   timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX idx_audit_events_occurred ON audit_events (occurred_at DESC);
CREATE INDEX idx_audit_events_user ON audit_events (user_id, occurred_at DESC);

-- Debezium Outbox EventRouter table (same-tx INSERT + DELETE zero-bloat pattern).
CREATE TABLE outbox_events (
    id             uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    aggregate_type text NOT NULL,
    aggregate_id   text NOT NULL,
    partition_key  text NOT NULL,
    event_type     text NOT NULL,
    schema_version int NOT NULL DEFAULT 1 CHECK (schema_version > 0),
    user_id        uuid,
    trace_id       text NOT NULL DEFAULT '',
    payload        text NOT NULL,
    created_at     timestamptz NOT NULL DEFAULT now()
);

-- Debezium heartbeat table to advance PG logical replication slot LSN during idle windows.
CREATE TABLE debezium_heartbeat (
    id         int PRIMARY KEY,
    updated_at timestamptz NOT NULL DEFAULT now()
);

-- Phase 8 reserved placeholder table for cloud desktop sandboxes.
CREATE TABLE desktop_sandboxes (
    id                uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id           uuid NOT NULL UNIQUE REFERENCES user_accounts(id) ON DELETE CASCADE,
    external_id       text NOT NULL DEFAULT '',
    template_id       text NOT NULL DEFAULT '',
    status            text NOT NULL DEFAULT 'cold'
        CHECK (status IN ('cold', 'running', 'paused', 'destroyed')),
    dek_wrapped       text NOT NULL DEFAULT '',
    envd_token_enc    text NOT NULL DEFAULT '',
    traffic_token_enc text NOT NULL DEFAULT '',
    paused_at         timestamptz,
    created_at        timestamptz NOT NULL DEFAULT now(),
    updated_at        timestamptz NOT NULL DEFAULT now()
);
