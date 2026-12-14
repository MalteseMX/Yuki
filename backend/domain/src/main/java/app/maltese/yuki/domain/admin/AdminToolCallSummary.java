package app.maltese.yuki.domain.admin;

import java.time.Instant;
import java.util.UUID;

public record AdminToolCallSummary(
        UUID id,
        UUID userId,
        String userDisplayName,
        UUID assistantId,
        String assistantName,
        UUID runId,
        int epoch,
        int stepNo,
        UUID parentToolCallId,
        Integer programCallIndex,
        String toolName,
        String argumentsJson,
        String status,
        String reviewDecision,
        String reviewReason,
        String outputContent,
        int durationMs,
        Instant startedAt,
        Instant finishedAt
) {
}
