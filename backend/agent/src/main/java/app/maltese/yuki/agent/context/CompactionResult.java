package app.maltese.yuki.agent.context;

/**
 * Result of a synchronous context compaction advancing the assistant to a new epoch.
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
