package app.maltese.yuki.domain.tool;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ToolCallRepository {

    ToolCallRecord create(NewToolCall call);

    /**
     * Atomically reserves a deterministic tool call ID (e.g. UUIDv5 for PTC child calls).
     * Returns {@code true} if newly inserted, {@code false} if a row with the same ID already exists.
     */
    default boolean insertIfAbsent(NewToolCall call) {
        create(call);
        return true;
    }

    default Optional<ToolCallRecord> findById(UUID id) {
        return Optional.empty();
    }

    default Optional<ToolCallRecord> findByParentAndIndex(UUID parentToolCallId, int programCallIndex) {
        return Optional.empty();
    }

    void complete(
            UUID id,
            ToolCallStatus status,
            ReviewDecisionType reviewDecision,
            String reviewReason,
            String outputContent,
            int durationMs);

    default void markOutcomeUnknown(UUID id, String reason) {
        complete(id, ToolCallStatus.OUTCOME_UNKNOWN, ReviewDecisionType.SKIPPED, reason, reason, 0);
    }

    List<ToolCallRecord> listByRunId(UUID userId, UUID runId);
}
