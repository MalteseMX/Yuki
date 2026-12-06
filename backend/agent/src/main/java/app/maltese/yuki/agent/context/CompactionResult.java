package app.maltese.yuki.agent.context;

/**
 * Result of a synchronous Step 3 context compaction advancing the conversation to a new epoch.
 */
public record CompactionResult(
        int oldEpoch,
        int newEpoch,
        int summarizedItems,
        int retainedItems,
        String summaryText,
        int newEstimatedTokens
) {
}
