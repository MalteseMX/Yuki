package app.maltese.yuki.domain.agent;

import java.util.List;

/**
 * Inclusive {@code context_items} ID bounds (with optional message sequence bounds and run IDs)
 * within an epoch for anchoring {@code :Episode} nodes.
 */
public record ContextRangeBounds(
        int epoch,
        long startItemId,
        long endItemId,
        Long startSeq,
        Long endSeq,
        List<String> runIds
) {

    public ContextRangeBounds(int epoch, long startItemId, long endItemId) {
        this(epoch, startItemId, endItemId, null, null, List.of());
    }

    public ContextRangeBounds {
        runIds = runIds == null ? List.of() : List.copyOf(runIds);
    }
}
