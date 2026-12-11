package app.maltese.yuki.domain.tool;

import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.time.Instant;
import java.util.UUID;

/**
 * Metadata carried out of {@code execution} into {@code agent}/{@code worker} when a sensitive tool
 * call requires user-in-the-loop approval via an assistant chat bubble card.
 */
public record PendingApprovalInfo(
        UUID approvalId,
        UUID toolCallId,
        String toolName,
        String argumentsJson,
        String argumentsSha256,
        RiskLevel riskLevel,
        String userSummary,
        String reason,
        Instant expiresAt
) {

    public PendingApprovalInfo {
        DomainPreconditions.requireNonNull(approvalId, "approvalId");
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
