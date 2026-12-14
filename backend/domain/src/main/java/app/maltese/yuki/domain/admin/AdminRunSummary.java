package app.maltese.yuki.domain.admin;

import java.time.Instant;
import java.util.UUID;

public record AdminRunSummary(
        UUID id,
        UUID userId,
        String userDisplayName,
        String userEmail,
        UUID assistantId,
        String assistantName,
        UUID rootRunId,
        UUID parentRunId,
        int depth,
        String agentRole,
        String workflowId,
        String triggerType,
        String status,
        int stepCount,
        long inputTokens,
        long cachedTokens,
        long outputTokens,
        long reasoningTokens,
        String errorJson,
        Instant startedAt,
        Instant finishedAt
) {
}
