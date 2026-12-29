-- Track active browser usage separately from initial start time so active sessions stay alive.
ALTER TABLE browser_sandboxes
    ADD COLUMN last_active_at timestamptz;

UPDATE browser_sandboxes
SET last_active_at = COALESCE(last_started_at, updated_at, created_at)
WHERE last_active_at IS NULL;

CREATE INDEX idx_browser_sandboxes_running_active
    ON browser_sandboxes (last_active_at ASC)
    WHERE status = 'running';

-- Per-run browser human takeover requests (suspends agent browser actions until user resolves).
CREATE TABLE browser_takeovers (
    id              uuid PRIMARY KEY,
    user_id         uuid NOT NULL REFERENCES user_accounts(id) ON DELETE CASCADE,
    assistant_id    uuid NOT NULL REFERENCES assistants(id) ON DELETE CASCADE,
    run_id          uuid NOT NULL,
    tool_call_id    uuid NOT NULL,
    reason          text NOT NULL,
    instructions    text NOT NULL DEFAULT '',
    status          text NOT NULL DEFAULT 'pending'
        CHECK (status IN ('pending', 'completed', 'cancelled', 'expired')),
    resolution_note text NOT NULL DEFAULT '',
    expires_at      timestamptz NOT NULL,
    resolved_at     timestamptz,
    created_at      timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX idx_browser_takeovers_assistant_pending
    ON browser_takeovers (assistant_id, created_at DESC)
    WHERE status = 'pending';
