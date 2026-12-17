-- Memory V2 cleanup: drop retired L2 episodic & L3 epoch summary tables and obsolete system_settings keys.

DROP TABLE IF EXISTS epoch_summary_chunks;
DROP TABLE IF EXISTS epoch_summaries;
DROP TABLE IF EXISTS episodic_memories;

DELETE FROM system_settings
WHERE key IN (
    'curatorModel',
    'curatorReasoningEffort',
    'summaryModel',
    'summaryReasoningEffort'
);
