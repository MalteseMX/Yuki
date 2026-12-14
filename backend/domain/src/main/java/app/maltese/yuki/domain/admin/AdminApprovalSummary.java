package app.maltese.yuki.domain.admin;

import java.time.Instant;
import java.util.UUID;

public record AdminApprovalSummary(
        UUID id,
        UUID userId,
        String userDisplayName,
        UUID assistantId,
        String assistantName,
        UUID runId,
        UUID toolCallId,
        String toolName,
        String argumentsJson,
        String riskLevel,
        String userSummary,
        String reason,
        String status,
        String decidedNote,
        Instant decidedAt,
        Instant expiresAt,
        Instant createdAt
) {
}
