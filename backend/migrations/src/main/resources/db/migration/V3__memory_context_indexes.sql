-- Composite assistant-scoped pg_bigm GIN index so high-frequency CJK bigrams only scan
-- the target assistant's posting list instead of intersecting across all tenants.
CREATE EXTENSION IF NOT EXISTS btree_gin;

DROP INDEX IF EXISTS idx_context_items_search_bigm;

CREATE INDEX idx_context_items_search_bigm
    ON context_items USING gin (assistant_id, lower(search_text) gin_bigm_ops)
    WHERE item_type NOT IN ('reasoning', 'system_reminder')
      AND search_text <> '';
