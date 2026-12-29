package app.maltese.yuki.common.workflow;

import java.util.Objects;
import java.util.UUID;

/**
 * Shared Temporal workflow identifier conventions used by both {@code api} (outbox/run creation)
 * and {@code worker} (dispatch/execution).
 */
public final class WorkflowIds {

    private WorkflowIds() {
    }

    public static String assistantLoop(UUID userId, UUID assistantId) {
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(assistantId, "assistantId must not be null");
        return "assistant-loop:" + userId + ":" + assistantId;
    }
}
