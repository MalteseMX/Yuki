package app.maltese.yuki.domain.agent;

import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.time.Instant;
import java.util.UUID;

public record ContextItem(
        long id,
        UUID userId,
        UUID conversationId,
        UUID runId,
        int epoch,
        int stepNo,
        ContextItemType itemType,
        UUID refMessageId,
        Long coreRevInjected,
        String payloadJson,
        String searchText,
        int tokenCount,
        Instant createdAt
) {

    public ContextItem {
        DomainPreconditions.requirePositive(id, "id");
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(conversationId, "conversationId");
        DomainPreconditions.requirePositive(epoch, "epoch");
        DomainPreconditions.requireNonNegative(stepNo, "stepNo");
        DomainPreconditions.requireNonNull(itemType, "itemType");
        DomainPreconditions.requireNonBlank(payloadJson, "payloadJson");
        searchText = searchText == null ? "" : searchText;
        DomainPreconditions.requireNonNegative(tokenCount, "tokenCount");
        DomainPreconditions.requireNonNull(createdAt, "createdAt");
    }
}
