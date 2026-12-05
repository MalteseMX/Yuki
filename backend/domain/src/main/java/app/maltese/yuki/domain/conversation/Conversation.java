package app.maltese.yuki.domain.conversation;

import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.JsonObject;
import app.maltese.yuki.domain.shared.ReasoningEffort;

import java.time.Instant;
import java.util.UUID;

public record Conversation(
        UUID id,
        UUID userId,
        UUID folderId,
        String title,
        UUID defaultAgentProfileId,
        String modelName,
        ReasoningEffort reasoningEffort,
        JsonObject modelConfig,
        int currentEpoch,
        long lastInjectedCoreRev,
        long lastSeq,
        boolean pinned,
        Instant archivedAt,
        Instant createdAt,
        Instant updatedAt
) {

    public Conversation {
        DomainPreconditions.requireNonNull(id, "id");
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonBlank(title, "title");
        DomainPreconditions.requireNonBlank(modelName, "modelName");
        DomainPreconditions.requireNonNull(reasoningEffort, "reasoningEffort");
        DomainPreconditions.requireNonNull(modelConfig, "modelConfig");
        DomainPreconditions.requirePositive(currentEpoch, "currentEpoch");
        DomainPreconditions.requireNonNegative(lastInjectedCoreRev, "lastInjectedCoreRev");
        DomainPreconditions.requireNonNegative(lastSeq, "lastSeq");
        DomainPreconditions.requireNonNull(createdAt, "createdAt");
        DomainPreconditions.requireNonNull(updatedAt, "updatedAt");
    }
}
