package app.maltese.yuki.domain.tool;

import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.time.Instant;
import java.util.UUID;

/**
 * User-in-the-loop approval record created when automatic review rejects/escalates a sensitive tool call.
 * Freezes {@code argumentsJson} with {@code argumentsSha256} so execution cannot bait-and-switch arguments.
 */
public record ToolApproval(
        UUID id,
        UUID userId,
        UUID assistantId,
        UUID runId,
        UUID toolCallId,
        String toolName,
        String argumentsJson,
        String argumentsSha256,
        RiskLevel riskLevel,
        String userSummary,
        String reason,
        ToolApprovalStatus status,
        String decidedNote,
        Instant decidedAt,
        Instant expiresAt,
        Instant createdAt
) {

    public ToolApproval {
        DomainPreconditions.requireNonNull(id, "id");
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        DomainPreconditions.requireNonNull(runId, "runId");
        DomainPreconditions.requireNonNull(toolCallId, "toolCallId");
        DomainPreconditions.requireNonBlank(toolName, "toolName");
        argumentsJson = (argumentsJson == null || argumentsJson.isBlank()) ? "{}" : argumentsJson;
        DomainPreconditions.requireNonBlank(argumentsSha256, "argumentsSha256");
        DomainPreconditions.requireNonNull(riskLevel, "riskLevel");
        DomainPreconditions.requireNonBlank(userSummary, "userSummary");
        reason = reason == null ? "" : reason;
        DomainPreconditions.requireNonNull(status, "status");
        decidedNote = decidedNote == null ? "" : decidedNote;
        DomainPreconditions.requireNonNull(expiresAt, "expiresAt");
        DomainPreconditions.requireNonNull(createdAt, "createdAt");
    }
}
