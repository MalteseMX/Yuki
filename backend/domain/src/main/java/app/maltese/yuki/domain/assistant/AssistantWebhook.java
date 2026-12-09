package app.maltese.yuki.domain.assistant;

import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.time.Instant;
import java.util.UUID;

public record AssistantWebhook(
        UUID id,
        UUID userId,
        UUID assistantId,
        String name,
        String description,
        String tokenHash,
        String tokenPrefix,
        boolean enabled,
        boolean disabledByAdmin,
        long triggerCount,
        Instant lastTriggeredAt,
        String lastStatus,
        String lastError,
        Instant createdAt,
        Instant updatedAt
) {

    public AssistantWebhook {
        DomainPreconditions.requireNonNull(id, "id");
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        DomainPreconditions.requireNonBlank(name, "name");
        description = description == null ? "" : description;
        DomainPreconditions.requireNonBlank(tokenHash, "tokenHash");
        DomainPreconditions.requireNonBlank(tokenPrefix, "tokenPrefix");
        DomainPreconditions.requireNonNegative(triggerCount, "triggerCount");
        lastStatus = lastStatus == null ? "" : lastStatus;
        lastError = lastError == null ? "" : lastError;
        DomainPreconditions.requireNonNull(createdAt, "createdAt");
        DomainPreconditions.requireNonNull(updatedAt, "updatedAt");
    }
}
