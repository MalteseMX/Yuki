-- Rename per-assistant sandbox table from desktop_sandboxes to browser_sandboxes
-- to reflect the browser-only Chromium + shell sandbox architecture.

ALTER TABLE desktop_sandboxes RENAME TO browser_sandboxes;
ALTER TABLE browser_sandboxes RENAME CONSTRAINT desktop_sandboxes_pkey TO browser_sandboxes_pkey;
ALTER TABLE browser_sandboxes RENAME CONSTRAINT desktop_sandboxes_assistant_id_key TO browser_sandboxes_assistant_id_key;
ALTER TABLE browser_sandboxes RENAME CONSTRAINT desktop_sandboxes_user_id_fkey TO browser_sandboxes_user_id_fkey;
ALTER TABLE browser_sandboxes RENAME CONSTRAINT desktop_sandboxes_assistant_id_fkey TO browser_sandboxes_assistant_id_fkey;
ALTER TABLE browser_sandboxes RENAME CONSTRAINT desktop_sandboxes_status_check TO browser_sandboxes_status_check;
