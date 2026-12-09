package app.maltese.yuki.domain.assistant;

import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.JsonObject;

import java.util.UUID;

public record NewAssistantMessage(
        UUID userId,
        UUID assistantId,
        String clientMsgId,
        MessageRole role,
        MessageSenderType senderType,
        UUID runId,
        UUID toolCallId,
        String contentText,
        JsonObject partsJson,
        Long replyToSeq
) {

    public NewAssistantMessage {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        if (clientMsgId != null && clientMsgId.isBlank()) {
            clientMsgId = null;
        }
        DomainPreconditions.requireNonNull(role, "role");
        DomainPreconditions.requireNonNull(senderType, "senderType");
        contentText = contentText == null ? "" : contentText;
        partsJson = partsJson == null ? JsonObject.EMPTY_ARRAY : partsJson;
    }
}
