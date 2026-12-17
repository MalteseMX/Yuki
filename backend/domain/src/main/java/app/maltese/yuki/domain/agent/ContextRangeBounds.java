package app.maltese.yuki.domain.agent;

/**
 * Inclusive {@code context_items} ID bounds within an epoch for anchoring {@code :Episode} nodes.
 */
public record ContextRangeBounds(
        int epoch,
        long startItemId,
        long endItemId
) {
}
