package app.maltese.yuki.domain.tool;

import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.time.Instant;
import java.util.UUID;

public record ToolCallRecord(
        UUID id,
        UUID userId,
        UUID conversationId,
        UUID runId,
        int epoch,
        int stepNo,
        UUID parentToolCallId,
        Integer programCallIndex,
        String providerCallId,
        String toolName,
        String argumentsJson,
        ToolCallStatus status,
        ReviewDecisionType reviewDecision,
        String reviewReason,
        String outputContent,
        int durationMs,
        Instant startedAt,
        Instant finishedAt
) {

    public ToolCallRecord {
        DomainPreconditions.requireNonNull(id, "id");
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(conversationId, "conversationId");
        DomainPreconditions.requireNonNull(runId, "runId");
        DomainPreconditions.requirePositive(epoch, "epoch");
        DomainPreconditions.requireNonNegative(stepNo, "stepNo");
        providerCallId = providerCallId == null ? "" : providerCallId;
        DomainPreconditions.requireNonBlank(toolName, "toolName");
        argumentsJson = (argumentsJson == null || argumentsJson.isBlank()) ? "{}" : argumentsJson;
        DomainPreconditions.requireNonNull(status, "status");
        DomainPreconditions.requireNonNull(reviewDecision, "reviewDecision");
        reviewReason = reviewReason == null ? "" : reviewReason;
        outputContent = outputContent == null ? "" : outputContent;
        DomainPreconditions.requireNonNegative(durationMs, "durationMs");
        DomainPreconditions.requireNonNull(startedAt, "startedAt");
    }
}
