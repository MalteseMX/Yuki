-- =============================================================================
-- V2: Dynamic Model Catalog, Search Providers (Tavily), System Settings,
--     and Admin RBAC / Session / TOTP Security
-- =============================================================================

-- 1. Extend model_providers to support both LLM and Search (Tavily) providers,
--    key hints, default selection, and provider-specific extra configuration.
ALTER TABLE model_providers
    DROP CONSTRAINT IF EXISTS model_providers_protocol_check;

ALTER TABLE model_providers
    ADD COLUMN IF NOT EXISTS category text NOT NULL DEFAULT 'llm',
    ADD COLUMN IF NOT EXISTS api_key_hint text NOT NULL DEFAULT '',
    ADD COLUMN IF NOT EXISTS extra_config jsonb NOT NULL DEFAULT '{}'::jsonb,
    ADD COLUMN IF NOT EXISTS is_default boolean NOT NULL DEFAULT false;

ALTER TABLE model_providers
    ALTER COLUMN api_key_enc SET DEFAULT '';

ALTER TABLE model_providers
    ADD CONSTRAINT model_providers_category_check
        CHECK (category IN ('llm', 'search')),
    ADD CONSTRAINT model_providers_protocol_check
        CHECK (protocol IN ('openai_responses', 'tavily'));

CREATE INDEX IF NOT EXISTS idx_model_providers_category_enabled
    ON model_providers (category, enabled, priority ASC, weight DESC);

CREATE UNIQUE INDEX IF NOT EXISTS idx_model_providers_single_default_per_category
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

-- 2. Model catalog bound to LLM providers (both chat and embedding models).
CREATE TABLE provider_models (
    id                       uuid PRIMARY KEY DEFAULT gen_random_uuid(),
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
    'gpt-5.4',
    'GPT-5.4',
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

-- 3. Dynamic runtime system settings (hot-reloaded across API & Worker via Redis Pub/Sub).
CREATE TABLE system_settings (
    key        text PRIMARY KEY,
    value_json jsonb NOT NULL,
    updated_by uuid REFERENCES admin_accounts(id) ON DELETE SET NULL,
    updated_at timestamptz NOT NULL DEFAULT now()
);

INSERT INTO system_settings (key, value_json) VALUES
    ('defaultModel', '"gpt-5.4"'::jsonb),
    ('defaultReasoningEffort', '"medium"'::jsonb),
    ('reviewerModel', '"gpt-4.1-mini"'::jsonb),
    ('reviewerReasoningEffort', '"low"'::jsonb),
    ('curatorModel', '"gpt-4.1-mini"'::jsonb),
    ('curatorReasoningEffort', '"low"'::jsonb),
    ('compactModel', '"gpt-4.1-mini"'::jsonb),
    ('compactReasoningEffort', '"low"'::jsonb),
    ('summaryModel', '"gpt-4.1-mini"'::jsonb),
    ('summaryReasoningEffort', '"low"'::jsonb),
    ('embeddingModel', '"text-embedding-3-small"'::jsonb),
    ('maxInputTokens', '272000'::jsonb),
    ('maxOutputTokens', '128000'::jsonb),
    ('compactRatio', '0.8'::jsonb),
    ('softStepWarn', '500'::jsonb),
    ('hardStepGrace', '50'::jsonb),
    ('coalesceMs', '800'::jsonb)
ON CONFLICT (key) DO NOTHING;

-- 4. Admin account TOTP 2FA & active session tracking.
ALTER TABLE admin_accounts
    ADD COLUMN IF NOT EXISTS totp_enabled boolean NOT NULL DEFAULT false,
    ADD COLUMN IF NOT EXISTS totp_pending_secret_enc text;

CREATE TABLE admin_sessions (
    id           uuid PRIMARY KEY DEFAULT gen_random_uuid(),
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
    id         uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    admin_id   uuid NOT NULL REFERENCES admin_accounts(id) ON DELETE CASCADE,
    code_hash  text NOT NULL,
    used_at    timestamptz,
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX idx_admin_recovery_codes_admin ON admin_totp_recovery_codes (admin_id);
