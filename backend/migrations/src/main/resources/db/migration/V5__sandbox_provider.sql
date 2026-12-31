-- =============================================================================
-- V5: Sandbox Provider Support (E2B managed via Admin Console)
-- =============================================================================
-- Moves E2B credentials and template configuration from static environment
-- variables into the encrypted `model_providers` catalog (`category = 'sandbox'`,
-- `protocol = 'e2b'`), enabling live hot-reload across api & worker without
-- container restarts and remote E2B template build/verification from Admin UI.

DO $$
DECLARE
    con_name text;
BEGIN
    FOR con_name IN
        SELECT c.conname
        FROM pg_constraint c
        JOIN pg_class t ON t.oid = c.conrelid
        WHERE t.relname = 'model_providers'
          AND c.contype = 'c'
          AND (
              pg_get_constraintdef(c.oid) ILIKE '%category%'
              OR pg_get_constraintdef(c.oid) ILIKE '%protocol%'
          )
    LOOP
        EXECUTE format('ALTER TABLE model_providers DROP CONSTRAINT IF EXISTS %I', con_name);
    END LOOP;
END $$;

ALTER TABLE model_providers
    ADD CONSTRAINT model_providers_category_check
        CHECK (category IN ('llm', 'search', 'sandbox'));

ALTER TABLE model_providers
    ADD CONSTRAINT model_providers_protocol_check
        CHECK (protocol IN ('openai_responses', 'tavily', 'e2b'));

-- Seed baseline E2B sandbox provider (disabled until admin supplies an API key and enables it).
INSERT INTO model_providers (
    id, name, category, protocol, base_url, api_key_enc, api_key_hint, key_version,
    weight, priority, enabled, rpm_limit, tpm_limit, extra_config, is_default
)
SELECT
    '01950000-0000-7000-8000-000000000003'::uuid,
    'E2B',
    'sandbox',
    'e2b',
    'https://api.e2b.app',
    '',
    '',
    'v1',
    100,
    10,
    false,
    0,
    0,
    '{
      "templateId": "yuki-browser-v1",
      "sandboxDomain": "e2b.app",
      "cpuCount": 2,
      "memoryMB": 2048,
      "sandboxTimeoutSeconds": 900,
      "daemonDownloadUrl": "https://github.com/MalteseMX/Yuki/releases/download/sandbox-daemon/yuki-daemon-linux-amd64",
      "sourceImage": "",
      "proxyUrl": "",
      "allowPrivateNav": false
    }'::jsonb,
    NOT EXISTS (SELECT 1 FROM model_providers WHERE category = 'sandbox' AND is_default = true)
WHERE NOT EXISTS (SELECT 1 FROM model_providers WHERE name = 'E2B');
