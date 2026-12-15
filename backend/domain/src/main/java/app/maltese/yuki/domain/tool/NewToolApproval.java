package app.maltese.yuki.domain.tool;

import app.maltese.yuki.common.id.UuidV7;
import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.time.Instant;
import java.util.UUID;

public record NewToolApproval(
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
        Instant expiresAt
) {

    public NewToolApproval {
        id = id == null ? UuidV7.next() : id;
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
        DomainPreconditions.requireNonNull(expiresAt, "expiresAt");
    }
}
