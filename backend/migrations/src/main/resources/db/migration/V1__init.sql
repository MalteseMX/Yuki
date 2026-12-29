-- Yuki V1 initial PostgreSQL 17+ schema (Multi-Assistant Personal Agent).
-- Compatible with PostgreSQL 17+. All UUID primary keys are generated explicitly by
-- application code as RFC 9562 monotonic UUIDv7 (no database-side UUID defaults).

CREATE EXTENSION IF NOT EXISTS pg_bigm;

-- =============================================================================
-- 1. Accounts, Devices, Admin RBAC & Security
-- =============================================================================

CREATE TABLE user_accounts (
    id                uuid PRIMARY KEY,
    email             text NOT NULL UNIQUE,
    username          text NOT NULL UNIQUE,
    password_hash     text NOT NULL DEFAULT '',
    display_name      text NOT NULL DEFAULT '',
    avatar_asset_id   uuid,
    status            text NOT NULL DEFAULT 'active'
        CHECK (status IN ('active', 'suspended')),
    email_verified_at timestamptz,
    totp_secret_enc   text NOT NULL DEFAULT '',
    totp_enabled      boolean NOT NULL DEFAULT false,
    local_db_key_enc  text NOT NULL DEFAULT '',
    settings_json     jsonb NOT NULL DEFAULT '{}'::jsonb,
    created_at        timestamptz NOT NULL DEFAULT now(),
    updated_at        timestamptz NOT NULL DEFAULT now(),
    deleted_at        timestamptz
);

CREATE INDEX idx_user_accounts_active
    ON user_accounts (status, created_at DESC)
    WHERE deleted_at IS NULL;

CREATE TABLE admin_accounts (
    id                      uuid PRIMARY KEY,
    email                   text NOT NULL UNIQUE,
    password_hash           text NOT NULL,
    display_name            text NOT NULL DEFAULT '',
    role                    text NOT NULL DEFAULT 'admin'
        CHECK (role IN ('super_admin', 'admin', 'auditor')),
    status                  text NOT NULL DEFAULT 'active'
        CHECK (status IN ('active', 'suspended')),
    totp_secret_enc         text,
    totp_enabled            boolean NOT NULL DEFAULT false,
    totp_pending_secret_enc text,
    created_at              timestamptz NOT NULL DEFAULT now(),
    updated_at              timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE admin_sessions (
    id           uuid PRIMARY KEY,
    admin_id     uuid NOT NULL REFERENCES admin_accounts(id) ON DELETE CASCADE,
    device_name  text NOT NULL DEFAULT '',
    ip_address   text NOT NULL DEFAULT '',
    user_agent   text NOT NULL DEFAULT '',
    expires_at   timestamptz NOT NULL,
    revoked_at   timestamptz,
    last_seen_at timestamptz NOT NULL DEFAULT now(),
    created_at   timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX idx_admin_sessions_admin ON admin_sessions (admin_id, created_at DESC);

CREATE TABLE admin_totp_recovery_codes (
    id         uuid PRIMARY KEY,
    admin_id   uuid NOT NULL REFERENCES admin_accounts(id) ON DELETE CASCADE,
    code_hash  text NOT NULL,
    used_at    timestamptz,
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX idx_admin_recovery_codes_admin ON admin_totp_recovery_codes (admin_id);

CREATE TABLE user_sessions (
    id                 uuid PRIMARY KEY,
    user_id            uuid NOT NULL REFERENCES user_accounts(id) ON DELETE CASCADE,
    refresh_token_hash text NOT NULL UNIQUE,
    device_id          text NOT NULL DEFAULT '',
    device_name        text NOT NULL DEFAULT '',
    platform           text NOT NULL DEFAULT 'web'
        CHECK (platform IN ('ios', 'android', 'web')),
    expires_at         timestamptz NOT NULL,
    last_seen_at       timestamptz NOT NULL DEFAULT now(),
    revoked_at         timestamptz,
    created_at         timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX idx_user_sessions_user_active
    ON user_sessions (user_id, expires_at DESC)
    WHERE revoked_at IS NULL;

CREATE TABLE user_devices (
    id         uuid PRIMARY KEY,
    user_id    uuid NOT NULL REFERENCES user_accounts(id) ON DELETE CASCADE,
    device_id  text NOT NULL,
    platform   text NOT NULL CHECK (platform IN ('ios', 'android', 'web')),
    push_token text NOT NULL DEFAULT '',
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (user_id, device_id)
);

CREATE INDEX idx_user_devices_user ON user_devices (user_id);

CREATE TABLE oauth_identities (
    id                uuid PRIMARY KEY,
    user_id           uuid NOT NULL REFERENCES user_accounts(id) ON DELETE CASCADE,
    provider          text NOT NULL,
    provider_user_id  text NOT NULL,
    provider_username text NOT NULL DEFAULT '',
    provider_email    text NOT NULL DEFAULT '',
    avatar_url        text NOT NULL DEFAULT '',
    created_at        timestamptz NOT NULL DEFAULT now(),
    UNIQUE (provider, provider_user_id)
);

CREATE INDEX idx_oauth_identities_user ON oauth_identities (user_id);

CREATE TABLE totp_recovery_codes (
    id         uuid PRIMARY KEY,
    user_id    uuid NOT NULL REFERENCES user_accounts(id) ON DELETE CASCADE,
    code_hash  text NOT NULL,
    used_at    timestamptz,
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX idx_totp_recovery_codes_user_unused
    ON totp_recovery_codes (user_id)
    WHERE used_at IS NULL;

CREATE TABLE auth_verification_codes (
    id          uuid PRIMARY KEY,
    user_id     uuid REFERENCES user_accounts(id) ON DELETE CASCADE,
    email       text NOT NULL,
    purpose     text NOT NULL CHECK (purpose IN ('email_verify', 'password_reset')),
    code_hash   text NOT NULL,
    expires_at  timestamptz NOT NULL,
    consumed_at timestamptz,
    created_at  timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX idx_auth_verification_codes_lookup
    ON auth_verification_codes (email, purpose, expires_at DESC)
    WHERE consumed_at IS NULL;

-- =============================================================================
-- 2. Multi-Assistant, Messages, Schedules & Inbound Webhooks
-- =============================================================================

CREATE TABLE assistant_templates (
    id                   uuid PRIMARY KEY,
    name                 text NOT NULL,
    avatar_url           text NOT NULL DEFAULT '',
    bio                  text NOT NULL DEFAULT '',
    system_prompt        text NOT NULL DEFAULT '',
    default_model_name   text NOT NULL DEFAULT 'gpt-6.3-astra',
    default_model_config jsonb NOT NULL DEFAULT '{}'::jsonb,
    default_tool_config  jsonb NOT NULL DEFAULT '{}'::jsonb,
    sort_order           int NOT NULL DEFAULT 0,
    enabled              boolean NOT NULL DEFAULT true,
    created_at           timestamptz NOT NULL DEFAULT now(),
    updated_at           timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX idx_assistant_templates_enabled
    ON assistant_templates (sort_order ASC, created_at ASC)
    WHERE enabled = true;

CREATE TABLE assistants (
    id              uuid PRIMARY KEY,
    user_id         uuid NOT NULL REFERENCES user_accounts(id) ON DELETE CASCADE,
    name            text NOT NULL,
    avatar_asset_id uuid,
    bio             text NOT NULL DEFAULT '',
    system_prompt   text NOT NULL DEFAULT '',
    model_name      text NOT NULL DEFAULT 'gpt-6.3-astra',
    model_config    jsonb NOT NULL DEFAULT '{}'::jsonb,
    tool_config     jsonb NOT NULL DEFAULT '{}'::jsonb,
    last_seq        bigint NOT NULL DEFAULT 0 CHECK (last_seq >= 0),
    last_read_seq   bigint NOT NULL DEFAULT 0 CHECK (last_read_seq >= 0),
    unread_count    int NOT NULL DEFAULT 0 CHECK (unread_count >= 0),
    current_epoch   int NOT NULL DEFAULT 1 CHECK (current_epoch > 0),
    core_memory_rev bigint NOT NULL DEFAULT 0 CHECK (core_memory_rev >= 0),
    pinned          boolean NOT NULL DEFAULT false,
    archived        boolean NOT NULL DEFAULT false,
    last_message_at timestamptz,
    created_at      timestamptz NOT NULL DEFAULT now(),
    updated_at      timestamptz NOT NULL DEFAULT now(),
    deleted_at      timestamptz
);

CREATE INDEX idx_assistants_user_recent
    ON assistants (user_id, pinned DESC, last_message_at DESC NULLS LAST, updated_at DESC)
    WHERE deleted_at IS NULL;

CREATE TABLE agent_runs (
    id               uuid PRIMARY KEY,
    user_id          uuid NOT NULL REFERENCES user_accounts(id) ON DELETE CASCADE,
    assistant_id     uuid NOT NULL REFERENCES assistants(id) ON DELETE CASCADE,
    root_run_id      uuid NOT NULL,
    parent_run_id    uuid REFERENCES agent_runs(id) ON DELETE SET NULL,
    depth            int NOT NULL DEFAULT 0 CHECK (depth >= 0 AND depth <= 1),
    agent_role       text NOT NULL DEFAULT 'main',
    workflow_id      text NOT NULL,
    trigger_type     text NOT NULL
        CHECK (trigger_type IN ('user_message', 'schedule', 'webhook', 'proactive', 'subagent')),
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

CREATE INDEX idx_agent_runs_assistant ON agent_runs (assistant_id, started_at DESC);
CREATE INDEX idx_agent_runs_root ON agent_runs (root_run_id, depth ASC, started_at ASC);
CREATE INDEX idx_agent_runs_status ON agent_runs (status, started_at DESC);

CREATE TABLE messages (
    id            uuid PRIMARY KEY,
    user_id       uuid NOT NULL REFERENCES user_accounts(id) ON DELETE CASCADE,
    assistant_id  uuid NOT NULL REFERENCES assistants(id) ON DELETE CASCADE,
    seq           bigint NOT NULL CHECK (seq > 0),
    client_msg_id text,
    role          text NOT NULL CHECK (role IN ('user', 'assistant', 'system_event')),
    sender_type   text NOT NULL CHECK (sender_type IN ('user', 'send_message_tool', 'system')),
    run_id        uuid REFERENCES agent_runs(id) ON DELETE SET NULL,
    tool_call_id  uuid,
    content_text  text NOT NULL DEFAULT '',
    parts_json    jsonb NOT NULL DEFAULT '[]'::jsonb,
    reply_to_seq  bigint CHECK (reply_to_seq IS NULL OR reply_to_seq > 0),
    created_at    timestamptz NOT NULL DEFAULT now(),
    updated_at    timestamptz NOT NULL DEFAULT now(),
    UNIQUE (assistant_id, seq)
);

CREATE UNIQUE INDEX idx_messages_assistant_client_msg
    ON messages (assistant_id, client_msg_id)
    WHERE client_msg_id IS NOT NULL;

CREATE INDEX idx_messages_assistant_seq ON messages (assistant_id, seq ASC);

CREATE TABLE assistant_schedules (
    id                   uuid PRIMARY KEY,
    user_id              uuid NOT NULL REFERENCES user_accounts(id) ON DELETE CASCADE,
    assistant_id         uuid NOT NULL REFERENCES assistants(id) ON DELETE CASCADE,
    name                 text NOT NULL,
    schedule_type        text NOT NULL CHECK (schedule_type IN ('cron', 'once', 'interval')),
    cron_expr            text NOT NULL DEFAULT '',
    interval_minutes     int CHECK (interval_minutes IS NULL OR interval_minutes > 0),
    run_at               timestamptz,
    timezone             text NOT NULL DEFAULT 'Asia/Shanghai',
    prompt_payload       text NOT NULL,
    enabled              boolean NOT NULL DEFAULT true,
    temporal_schedule_id text NOT NULL DEFAULT '',
    last_triggered_at    timestamptz,
    created_at           timestamptz NOT NULL DEFAULT now(),
    updated_at           timestamptz NOT NULL DEFAULT now(),
    deleted_at           timestamptz
);

CREATE INDEX idx_assistant_schedules_user_active
    ON assistant_schedules (user_id, assistant_id, created_at DESC)
    WHERE deleted_at IS NULL;

CREATE TABLE assistant_webhooks (
    id                uuid PRIMARY KEY,
    user_id           uuid NOT NULL REFERENCES user_accounts(id) ON DELETE CASCADE,
    assistant_id      uuid NOT NULL REFERENCES assistants(id) ON DELETE CASCADE,
    name              text NOT NULL,
    description       text NOT NULL DEFAULT '',
    token_hash        text NOT NULL UNIQUE,
    token_prefix      text NOT NULL,
    enabled           boolean NOT NULL DEFAULT true,
    disabled_by_admin boolean NOT NULL DEFAULT false,
    trigger_count     bigint NOT NULL DEFAULT 0 CHECK (trigger_count >= 0),
    last_triggered_at timestamptz,
    last_status       text NOT NULL DEFAULT '',
    last_error        text NOT NULL DEFAULT '',
    created_at        timestamptz NOT NULL DEFAULT now(),
    updated_at        timestamptz NOT NULL DEFAULT now(),
    deleted_at        timestamptz
);

CREATE INDEX idx_assistant_webhooks_assistant_active
    ON assistant_webhooks (user_id, assistant_id, created_at DESC)
    WHERE deleted_at IS NULL;

-- =============================================================================
-- 3. L0 Context Window, Tool Calls & PTC Journal
-- =============================================================================

CREATE TABLE context_checkpoints (
    id                     bigserial PRIMARY KEY,
    user_id                uuid NOT NULL REFERENCES user_accounts(id) ON DELETE CASCADE,
    assistant_id           uuid NOT NULL REFERENCES assistants(id) ON DELETE CASCADE,
    epoch                  int NOT NULL CHECK (epoch > 0),
    summary_text           text NOT NULL,
    core_baseline_snapshot text NOT NULL DEFAULT '',
    baseline_core_rev      bigint NOT NULL DEFAULT 0,
    covers_until_item_id   bigint NOT NULL DEFAULT 0,
    covers_until_seq       bigint NOT NULL DEFAULT 0,
    token_count            int NOT NULL DEFAULT 0 CHECK (token_count >= 0),
    created_at             timestamptz NOT NULL DEFAULT now(),
    UNIQUE (assistant_id, epoch)
);

CREATE TABLE context_items (
    id                bigserial PRIMARY KEY,
    user_id           uuid NOT NULL REFERENCES user_accounts(id) ON DELETE CASCADE,
    assistant_id      uuid NOT NULL REFERENCES assistants(id) ON DELETE CASCADE,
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

CREATE INDEX idx_context_items_assistant_epoch
    ON context_items (assistant_id, epoch, id ASC);

CREATE INDEX idx_context_items_run_id
    ON context_items (assistant_id, run_id, id ASC)
    WHERE run_id IS NOT NULL;

CREATE INDEX idx_context_items_search_bigm
    ON context_items USING gin (lower(search_text) gin_bigm_ops)
    WHERE item_type NOT IN ('reasoning', 'system_reminder')
      AND search_text <> '';

CREATE TABLE tool_calls (
    id                  uuid PRIMARY KEY,
    user_id             uuid NOT NULL REFERENCES user_accounts(id) ON DELETE CASCADE,
    assistant_id        uuid NOT NULL REFERENCES assistants(id) ON DELETE CASCADE,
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
        CHECK (review_decision IN ('skipped', 'allow', 'deny', 'escalate_to_user')),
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
-- 4. Per-Assistant Long-Term Hot Memory (L1 Core Memory; L2 Graph lives in Neo4j 5)
-- =============================================================================

CREATE TABLE core_memory_sections (
    id           uuid PRIMARY KEY,
    user_id      uuid NOT NULL REFERENCES user_accounts(id) ON DELETE CASCADE,
    assistant_id uuid NOT NULL REFERENCES assistants(id) ON DELETE CASCADE,
    slug         text NOT NULL,
    title        text NOT NULL,
    description  text NOT NULL DEFAULT '',
    sort_order   int NOT NULL DEFAULT 0,
    created_at   timestamptz NOT NULL DEFAULT now(),
    UNIQUE (assistant_id, slug)
);

CREATE TABLE core_memory_entries (
    id           uuid PRIMARY KEY,
    user_id      uuid NOT NULL REFERENCES user_accounts(id) ON DELETE CASCADE,
    assistant_id uuid NOT NULL REFERENCES assistants(id) ON DELETE CASCADE,
    section_id   uuid NOT NULL REFERENCES core_memory_sections(id) ON DELETE CASCADE,
    entry_key    text NOT NULL,
    content      text NOT NULL,
    rev          bigint NOT NULL CHECK (rev > 0),
    updated_by   text NOT NULL
        CHECK (updated_by IN ('main_agent', 'user')),
    updated_at   timestamptz NOT NULL DEFAULT now(),
    deleted_at   timestamptz
);

CREATE UNIQUE INDEX idx_core_memory_entries_active_key
    ON core_memory_entries (section_id, entry_key)
    WHERE deleted_at IS NULL;

CREATE INDEX idx_core_memory_entries_assistant
    ON core_memory_entries (assistant_id)
    WHERE deleted_at IS NULL;

CREATE TABLE core_memory_revisions (
    rev            bigserial PRIMARY KEY,
    user_id        uuid NOT NULL REFERENCES user_accounts(id) ON DELETE CASCADE,
    assistant_id   uuid NOT NULL REFERENCES assistants(id) ON DELETE CASCADE,
    section_slug   text NOT NULL,
    entry_key      text NOT NULL,
    op             text NOT NULL CHECK (op IN ('upsert', 'delete')),
    value_after    text NOT NULL DEFAULT '',
    source_run_id  uuid REFERENCES agent_runs(id) ON DELETE SET NULL,
    source_step_no int,
    updated_by     text NOT NULL
        CHECK (updated_by IN ('main_agent', 'user')),
    created_at     timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX idx_core_memory_revisions_assistant_rev
    ON core_memory_revisions (assistant_id, rev ASC);

-- =============================================================================
-- 5. Per-Assistant Workspace, Media Assets & MCP Servers
-- =============================================================================

CREATE TABLE workspace_nodes (
    id           uuid PRIMARY KEY,
    user_id      uuid NOT NULL REFERENCES user_accounts(id) ON DELETE CASCADE,
    assistant_id uuid NOT NULL REFERENCES assistants(id) ON DELETE CASCADE,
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

CREATE UNIQUE INDEX idx_workspace_nodes_assistant_path_active
    ON workspace_nodes (assistant_id, path)
    WHERE deleted_at IS NULL;

CREATE INDEX idx_workspace_nodes_assistant_parent_active
    ON workspace_nodes (assistant_id, parent_path, node_type, name)
    WHERE deleted_at IS NULL;

CREATE TABLE media_assets (
    id            uuid PRIMARY KEY,
    user_id       uuid NOT NULL REFERENCES user_accounts(id) ON DELETE CASCADE,
    storage_key   text NOT NULL UNIQUE,
    thumbnail_key text NOT NULL DEFAULT '',
    upload_id     text NOT NULL DEFAULT '',
    part_bytes    int NOT NULL DEFAULT 5242880 CHECK (part_bytes > 0),
    mime_type     text NOT NULL,
    filename      text NOT NULL,
    size_bytes    bigint NOT NULL DEFAULT 0 CHECK (size_bytes >= 0),
    width         int CHECK (width IS NULL OR width > 0),
    height        int CHECK (height IS NULL OR height > 0),
    sha256        text NOT NULL DEFAULT '',
    upload_status text NOT NULL DEFAULT 'pending'
        CHECK (upload_status IN ('pending', 'uploaded', 'failed')),
    created_at    timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX idx_media_assets_user ON media_assets (user_id, created_at DESC);

CREATE TABLE mcp_servers (
    id                uuid PRIMARY KEY,
    user_id           uuid NOT NULL REFERENCES user_accounts(id) ON DELETE CASCADE,
    name              text NOT NULL,
    transport         text NOT NULL DEFAULT 'http' CHECK (transport IN ('http')),
    endpoint_or_cmd   text NOT NULL,
    args_json         jsonb NOT NULL DEFAULT '[]'::jsonb,
    headers_enc       text NOT NULL DEFAULT '',
    key_version       text NOT NULL DEFAULT 'v1',
    has_auth          boolean NOT NULL DEFAULT false,
    enabled           boolean NOT NULL DEFAULT true,
    cached_tools_json jsonb NOT NULL DEFAULT '[]'::jsonb,
    created_at        timestamptz NOT NULL DEFAULT now(),
    updated_at        timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX idx_mcp_servers_user ON mcp_servers (user_id, enabled);

-- =============================================================================
-- 6. Dynamic Model / Search Catalog, Runtime Settings & TCC Credit Ledger
-- =============================================================================

CREATE TABLE model_providers (
    id           uuid PRIMARY KEY,
    name         text NOT NULL UNIQUE,
    category     text NOT NULL DEFAULT 'llm'
        CHECK (category IN ('llm', 'search')),
    protocol     text NOT NULL DEFAULT 'openai_responses'
        CHECK (protocol IN ('openai_responses', 'tavily')),
    base_url     text NOT NULL,
    api_key_enc  text NOT NULL DEFAULT '',
    api_key_hint text NOT NULL DEFAULT '',
    key_version  text NOT NULL DEFAULT 'v1',
    weight       int NOT NULL DEFAULT 100 CHECK (weight > 0),
    priority     int NOT NULL DEFAULT 100,
    enabled      boolean NOT NULL DEFAULT true,
    rpm_limit    int NOT NULL DEFAULT 0 CHECK (rpm_limit >= 0),
    tpm_limit    bigint NOT NULL DEFAULT 0 CHECK (tpm_limit >= 0),
    extra_config jsonb NOT NULL DEFAULT '{}'::jsonb,
    is_default   boolean NOT NULL DEFAULT false,
    created_at   timestamptz NOT NULL DEFAULT now(),
    updated_at   timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX idx_model_providers_category_enabled
    ON model_providers (category, enabled, priority ASC, weight DESC);

CREATE UNIQUE INDEX idx_model_providers_single_default_per_category
    ON model_providers (category)
    WHERE is_default = true;

-- Seed baseline OpenAI (LLM) and Tavily (Search) providers when absent.
INSERT INTO model_providers (
    id, name, category, protocol, base_url, api_key_enc, api_key_hint, key_version,
    weight, priority, enabled, rpm_limit, tpm_limit, extra_config, is_default
)
SELECT
    '01950000-0000-7000-8000-000000000001'::uuid,
    'OpenAI',
    'llm',
    'openai_responses',
    'https://api.openai.com/v1',
    '',
    '',
    'v1',
    100,
    10,
    true,
    0,
    0,
    '{"timeoutSeconds": 600}'::jsonb,
    NOT EXISTS (SELECT 1 FROM model_providers WHERE category = 'llm' AND is_default = true)
WHERE NOT EXISTS (SELECT 1 FROM model_providers WHERE name = 'OpenAI');

INSERT INTO model_providers (
    id, name, category, protocol, base_url, api_key_enc, api_key_hint, key_version,
    weight, priority, enabled, rpm_limit, tpm_limit, extra_config, is_default
)
SELECT
    '01950000-0000-7000-8000-000000000002'::uuid,
    'Tavily',
    'search',
    'tavily',
    'https://api.tavily.com',
    '',
    '',
    'v1',
    100,
    10,
    true,
    0,
    0,
    '{"timeoutSeconds": 30, "cacheTtlSeconds": 600}'::jsonb,
    NOT EXISTS (SELECT 1 FROM model_providers WHERE category = 'search' AND is_default = true)
WHERE NOT EXISTS (SELECT 1 FROM model_providers WHERE name = 'Tavily');

CREATE TABLE provider_models (
    id                       uuid PRIMARY KEY,
    provider_id              uuid NOT NULL REFERENCES model_providers(id) ON DELETE CASCADE,
    model_id                 text NOT NULL,
    display_name             text NOT NULL,
    model_type               text NOT NULL DEFAULT 'chat'
        CHECK (model_type IN ('chat', 'embedding')),
    max_input_tokens         int NOT NULL DEFAULT 272000 CHECK (max_input_tokens >= 0),
    max_output_tokens        int NOT NULL DEFAULT 128000 CHECK (max_output_tokens >= 0),
    embedding_dimensions     int NOT NULL DEFAULT 0 CHECK (embedding_dimensions >= 0),
    supports_reasoning       boolean NOT NULL DEFAULT true,
    supports_vision          boolean NOT NULL DEFAULT true,
    default_reasoning_effort text NOT NULL DEFAULT 'medium'
        CHECK (default_reasoning_effort IN ('off', 'minimal', 'low', 'medium', 'high', 'xhigh')),
    is_default               boolean NOT NULL DEFAULT false,
    enabled                  boolean NOT NULL DEFAULT true,
    sort_order               int NOT NULL DEFAULT 50,
    created_at               timestamptz NOT NULL DEFAULT now(),
    updated_at               timestamptz NOT NULL DEFAULT now(),
    UNIQUE (provider_id, model_id)
);

CREATE INDEX idx_provider_models_provider
    ON provider_models (provider_id, sort_order ASC, model_id ASC);

CREATE INDEX idx_provider_models_type_enabled
    ON provider_models (model_type, enabled, sort_order ASC);

CREATE UNIQUE INDEX idx_provider_models_single_default_per_type
    ON provider_models (model_type)
    WHERE is_default = true;

-- Seed baseline chat & embedding models attached to OpenAI provider if present.
INSERT INTO provider_models (
    id, provider_id, model_id, display_name, model_type,
    max_input_tokens, max_output_tokens, embedding_dimensions,
    supports_reasoning, supports_vision, default_reasoning_effort,
    is_default, enabled, sort_order
)
SELECT
    '01950000-0000-7000-8000-000000000101'::uuid,
    p.id,
    'gpt-6.3-astra',
    'GPT-6.3 Astra',
    'chat',
    272000,
    128000,
    0,
    true,
    true,
    'medium',
    true,
    true,
    10
FROM model_providers p
WHERE p.name = 'OpenAI'
ON CONFLICT DO NOTHING;

INSERT INTO provider_models (
    id, provider_id, model_id, display_name, model_type,
    max_input_tokens, max_output_tokens, embedding_dimensions,
    supports_reasoning, supports_vision, default_reasoning_effort,
    is_default, enabled, sort_order
)
SELECT
    '01950000-0000-7000-8000-000000000103'::uuid,
    p.id,
    'gpt-6-luna',
    'GPT-6 Luna',
    'chat',
    272000,
    128000,
    0,
    true,
    true,
    'low',
    false,
    true,
    15
FROM model_providers p
WHERE p.name = 'OpenAI'
ON CONFLICT DO NOTHING;

INSERT INTO provider_models (
    id, provider_id, model_id, display_name, model_type,
    max_input_tokens, max_output_tokens, embedding_dimensions,
    supports_reasoning, supports_vision, default_reasoning_effort,
    is_default, enabled, sort_order
)
SELECT
    '01950000-0000-7000-8000-000000000102'::uuid,
    p.id,
    'text-embedding-3-small',
    'Text Embedding 3 Small',
    'embedding',
    8191,
    0,
    1536,
    false,
    false,
    'off',
    true,
    true,
    20
FROM model_providers p
WHERE p.name = 'OpenAI'
ON CONFLICT DO NOTHING;

CREATE TABLE system_settings (
    key        text PRIMARY KEY,
    value_json jsonb NOT NULL,
    updated_by uuid REFERENCES admin_accounts(id) ON DELETE SET NULL,
    updated_at timestamptz NOT NULL DEFAULT now()
);

INSERT INTO system_settings (key, value_json) VALUES
    ('defaultModel', '"gpt-6.3-astra"'::jsonb),
    ('defaultReasoningEffort', '"medium"'::jsonb),
    ('reviewerModel', '"gpt-6-luna"'::jsonb),
    ('reviewerReasoningEffort', '"low"'::jsonb),
    ('compactModel', '"gpt-6-luna"'::jsonb),
    ('compactReasoningEffort', '"low"'::jsonb),
    ('embeddingModel', '"text-embedding-3-small"'::jsonb),
    ('maxInputTokens', '272000'::jsonb),
    ('maxOutputTokens', '128000'::jsonb),
    ('compactRatio', '0.8'::jsonb),
    ('softStepWarn', '500'::jsonb),
    ('hardStepGrace', '50'::jsonb),
    ('coalesceMs', '800'::jsonb)
ON CONFLICT (key) DO NOTHING;

CREATE TABLE model_prices (
    id                         uuid PRIMARY KEY,
    model_name                 text NOT NULL,
    input_micros_per_1m        bigint NOT NULL CHECK (input_micros_per_1m >= 0),
    cached_input_micros_per_1m bigint NOT NULL CHECK (cached_input_micros_per_1m >= 0),
    output_micros_per_1m       bigint NOT NULL CHECK (output_micros_per_1m >= 0),
    effective_from             timestamptz NOT NULL DEFAULT now(),
    created_at                 timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX idx_model_prices_model_effective
    ON model_prices (model_name, effective_from DESC);

CREATE TABLE credit_accounts (
    user_id             uuid PRIMARY KEY REFERENCES user_accounts(id) ON DELETE CASCADE,
    balance_usd_micros  bigint NOT NULL DEFAULT 0,
    reserved_usd_micros bigint NOT NULL DEFAULT 0,
    status              text NOT NULL DEFAULT 'active'
        CHECK (status IN ('active', 'frozen')),
    frozen_reason       text NOT NULL DEFAULT '',
    frozen_at           timestamptz,
    updated_at          timestamptz NOT NULL DEFAULT now(),
    CHECK (reserved_usd_micros >= 0 AND balance_usd_micros >= reserved_usd_micros)
);

CREATE TABLE credit_reservations (
    id                  uuid PRIMARY KEY,
    user_id             uuid NOT NULL REFERENCES credit_accounts(user_id) ON DELETE CASCADE,
    assistant_id        uuid REFERENCES assistants(id) ON DELETE SET NULL,
    idempotency_key     text NOT NULL UNIQUE,
    run_id              uuid REFERENCES agent_runs(id) ON DELETE SET NULL,
    source_type         text NOT NULL CHECK (source_type IN ('llm', 'sandbox', 'search')),
    reserved_usd_micros bigint NOT NULL CHECK (reserved_usd_micros > 0),
    settled_usd_micros  bigint CHECK (settled_usd_micros IS NULL OR settled_usd_micros >= 0),
    status              text NOT NULL DEFAULT 'reserved'
        CHECK (status IN ('reserved', 'settled', 'released', 'expired')),
    expires_at          timestamptz NOT NULL,
    created_at          timestamptz NOT NULL DEFAULT now(),
    updated_at          timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX idx_credit_reservations_expiring
    ON credit_reservations (expires_at ASC)
    WHERE status = 'reserved';

CREATE TABLE credit_ledger (
    id                       bigserial PRIMARY KEY,
    user_id                  uuid NOT NULL REFERENCES credit_accounts(user_id) ON DELETE CASCADE,
    assistant_id             uuid REFERENCES assistants(id) ON DELETE SET NULL,
    reservation_id           uuid REFERENCES credit_reservations(id) ON DELETE SET NULL,
    idempotency_key          text NOT NULL UNIQUE,
    kind                     text NOT NULL
        CHECK (kind IN ('grant', 'usage', 'adjustment', 'reversal')),
    source_type              text NOT NULL
        CHECK (source_type IN ('llm', 'sandbox', 'search', 'adjustment')),
    product_key              text NOT NULL DEFAULT '',
    reason                   text NOT NULL DEFAULT '',
    reference_type           text NOT NULL DEFAULT '',
    reference_id             text NOT NULL DEFAULT '',
    reverses_entry_id        bigint REFERENCES credit_ledger(id) ON DELETE SET NULL,
    billable                 boolean NOT NULL DEFAULT true,
    delta_usd_micros         bigint NOT NULL,
    balance_after_usd_micros bigint NOT NULL,
    usage_lines_json         jsonb NOT NULL DEFAULT '[]'::jsonb,
    created_at               timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX idx_credit_ledger_user_created ON credit_ledger (user_id, id DESC);
CREATE INDEX idx_credit_ledger_user_source ON credit_ledger (user_id, source_type, id DESC);

-- =============================================================================
-- 7. Risk Policy, Audit, Debezium CDC Outbox & Browser-Only Sandboxes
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

CREATE TABLE tool_approvals (
    id               uuid PRIMARY KEY,
    user_id          uuid NOT NULL REFERENCES user_accounts(id) ON DELETE CASCADE,
    assistant_id     uuid NOT NULL REFERENCES assistants(id) ON DELETE CASCADE,
    run_id           uuid NOT NULL REFERENCES agent_runs(id) ON DELETE CASCADE,
    tool_call_id     uuid NOT NULL REFERENCES tool_calls(id) ON DELETE CASCADE,
    tool_name        text NOT NULL,
    arguments_json   jsonb NOT NULL DEFAULT '{}'::jsonb,
    arguments_sha256 text NOT NULL,
    risk_level       text NOT NULL DEFAULT 'high'
        CHECK (risk_level IN ('low', 'medium', 'high', 'critical')),
    user_summary     text NOT NULL,
    reason           text NOT NULL DEFAULT '',
    status           text NOT NULL DEFAULT 'pending'
        CHECK (status IN ('pending', 'approved', 'rejected', 'expired')),
    decided_note     text NOT NULL DEFAULT '',
    decided_at       timestamptz,
    expires_at       timestamptz NOT NULL,
    created_at       timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX idx_tool_approvals_assistant_status
    ON tool_approvals (user_id, assistant_id, status, created_at DESC);

CREATE INDEX idx_tool_approvals_pending_expiry
    ON tool_approvals (expires_at ASC)
    WHERE status = 'pending';

CREATE TABLE audit_events (
    id            uuid PRIMARY KEY,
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
    id             uuid PRIMARY KEY,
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

-- Per-assistant browser-only Chromium + shell sandbox state.
CREATE TABLE browser_sandboxes (
    id                uuid PRIMARY KEY,
    user_id           uuid NOT NULL REFERENCES user_accounts(id) ON DELETE CASCADE,
    assistant_id      uuid NOT NULL UNIQUE REFERENCES assistants(id) ON DELETE CASCADE,
    external_id       text NOT NULL DEFAULT '',
    template_id       text NOT NULL DEFAULT '',
    status            text NOT NULL DEFAULT 'cold'
        CHECK (status IN (
            'cold', 'creating', 'initializing', 'running',
            'pausing', 'paused', 'resuming', 'destroying', 'destroyed', 'failed'
        )),
    error_message     text NOT NULL DEFAULT '',
    dek_wrapped       text NOT NULL DEFAULT '',
    envd_token_enc    text NOT NULL DEFAULT '',
    traffic_token_enc text NOT NULL DEFAULT '',
    last_started_at   timestamptz,
    paused_at         timestamptz,
    last_backup_at    timestamptz,
    created_at        timestamptz NOT NULL DEFAULT now(),
    updated_at        timestamptz NOT NULL DEFAULT now()
);
