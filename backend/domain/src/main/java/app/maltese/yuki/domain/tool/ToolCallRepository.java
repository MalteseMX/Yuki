package app.maltese.yuki.domain.tool;

import java.util.List;
import java.util.UUID;

public interface ToolCallRepository {

    ToolCallRecord create(NewToolCall call);

    void complete(
            UUID id,
            ToolCallStatus status,
            ReviewDecisionType reviewDecision,
            String reviewReason,
            String outputContent,
            int durationMs);

    List<ToolCallRecord> listByRunId(UUID userId, UUID runId);
}
