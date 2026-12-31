-- Extensible per-model JSONB metadata (e.g. OpenRouter provider routing preferences & custom request metadata).
ALTER TABLE provider_models
    ADD COLUMN IF NOT EXISTS metadata jsonb NOT NULL DEFAULT '{}'::jsonb;
