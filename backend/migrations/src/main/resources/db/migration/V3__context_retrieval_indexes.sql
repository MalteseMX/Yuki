-- Memory V2: enable pg_trgm, scrub blacklisted search_text, and add context recall indexes.

CREATE EXTENSION IF NOT EXISTS pg_trgm;

UPDATE context_items
SET search_text = ''
WHERE item_type IN ('reasoning', 'system_reminder')
  AND search_text <> '';

CREATE INDEX IF NOT EXISTS idx_context_items_run_id
    ON context_items (assistant_id, run_id, id ASC)
    WHERE run_id IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_context_items_search_trgm
    ON context_items USING gin (lower(search_text) gin_trgm_ops)
    WHERE item_type NOT IN ('reasoning', 'system_reminder')
      AND search_text <> '';
