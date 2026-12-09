package app.maltese.yuki.domain.assistant;

import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.JsonObject;

import java.time.Instant;
import java.util.UUID;

public record AssistantMessage(
        UUID id,
        UUID userId,
        UUID assistantId,
        long seq,
        String clientMsgId,
        MessageRole role,
        MessageSenderType senderType,
        UUID runId,
        UUID toolCallId,
        String contentText,
        JsonObject partsJson,
        Long replyToSeq,
        Instant createdAt,
        Instant updatedAt
) {

    public AssistantMessage {
        DomainPreconditions.requireNonNull(id, "id");
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        DomainPreconditions.requirePositive(seq, "seq");
        DomainPreconditions.requireNonNull(role, "role");
        DomainPreconditions.requireNonNull(senderType, "senderType");
        contentText = contentText == null ? "" : contentText;
        partsJson = partsJson == null ? JsonObject.EMPTY_ARRAY : partsJson;
        DomainPreconditions.requireNonNull(createdAt, "createdAt");
        DomainPreconditions.requireNonNull(updatedAt, "updatedAt");
    }
}
