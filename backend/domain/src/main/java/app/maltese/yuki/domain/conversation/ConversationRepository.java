package app.maltese.yuki.domain.conversation;

import app.maltese.yuki.common.pagination.PageRequest;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ConversationRepository {

    Conversation create(NewConversation conversation);

    Optional<Conversation> findById(UUID userId, UUID conversationId);

    List<Conversation> listRecent(UUID userId, UUID folderId, PageRequest page);

    /**
     * Atomically increments {@code conversations.last_seq} and inserts a new message row.
     */
    Message appendMessage(UUID userId, UUID conversationId, UUID runId, MessageRole role, String contentText, String partsJson);

    List<Message> listMessages(UUID userId, UUID conversationId, long afterSeq, int limit);
}
