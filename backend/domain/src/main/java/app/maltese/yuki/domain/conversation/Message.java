package app.maltese.yuki.domain.conversation;

import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.JsonObject;

import java.time.Instant;
import java.util.UUID;

public record Message(
        UUID id,
        UUID userId,
        UUID conversationId,
        UUID runId,
        long seq,
        MessageRole role,
        String contentText,
        JsonObject partsJson,
        Instant createdAt
) {

    public Message {
        DomainPreconditions.requireNonNull(id, "id");
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(conversationId, "conversationId");
        DomainPreconditions.requirePositive(seq, "seq");
        DomainPreconditions.requireNonNull(role, "role");
        contentText = contentText == null ? "" : contentText;
        partsJson = partsJson == null ? JsonObject.EMPTY_ARRAY : partsJson;
        DomainPreconditions.requireNonNull(createdAt, "createdAt");
    }
}
