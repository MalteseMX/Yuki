package app.maltese.yuki.domain.assistant;

import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.JsonObject;

import java.time.Instant;
import java.util.UUID;

public record Assistant(
        UUID id,
        UUID userId,
        String name,
        UUID avatarAssetId,
        String bio,
        String systemPrompt,
        String modelName,
        JsonObject modelConfig,
        JsonObject toolConfig,
        long lastSeq,
        long lastReadSeq,
        int unreadCount,
        int currentEpoch,
        long coreMemoryRev,
        boolean pinned,
        boolean archived,
        Instant lastMessageAt,
        Instant createdAt,
        Instant updatedAt
) {

    public Assistant {
        DomainPreconditions.requireNonNull(id, "id");
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonBlank(name, "name");
        bio = bio == null ? "" : bio;
        systemPrompt = systemPrompt == null ? "" : systemPrompt;
        DomainPreconditions.requireNonBlank(modelName, "modelName");
        modelConfig = modelConfig == null ? JsonObject.EMPTY_OBJECT : modelConfig;
        toolConfig = toolConfig == null ? JsonObject.EMPTY_OBJECT : toolConfig;
        DomainPreconditions.requireNonNegative(lastSeq, "lastSeq");
        DomainPreconditions.requireNonNegative(lastReadSeq, "lastReadSeq");
        DomainPreconditions.requireNonNegative(unreadCount, "unreadCount");
        DomainPreconditions.requirePositive(currentEpoch, "currentEpoch");
        DomainPreconditions.requireNonNegative(coreMemoryRev, "coreMemoryRev");
        DomainPreconditions.requireNonNull(createdAt, "createdAt");
        DomainPreconditions.requireNonNull(updatedAt, "updatedAt");
    }
}
