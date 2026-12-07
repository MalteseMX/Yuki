package app.maltese.yuki.domain.tool;

import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.util.UUID;

public record NewToolCall(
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
        String argumentsJson
) {

    public NewToolCall {
        id = id == null ? UUID.randomUUID() : id;
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(conversationId, "conversationId");
        DomainPreconditions.requireNonNull(runId, "runId");
        DomainPreconditions.requirePositive(epoch, "epoch");
        DomainPreconditions.requireNonNegative(stepNo, "stepNo");
        providerCallId = providerCallId == null ? "" : providerCallId;
        DomainPreconditions.requireNonBlank(toolName, "toolName");
        argumentsJson = (argumentsJson == null || argumentsJson.isBlank()) ? "{}" : argumentsJson;
    }
}
