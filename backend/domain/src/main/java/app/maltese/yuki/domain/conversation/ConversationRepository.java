package app.maltese.yuki.domain.conversation;

import app.maltese.yuki.common.pagination.PageRequest;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ConversationRepository {

    Conversation create(NewConversation conversation);

    Optional<Conversation> findById(UUID userId, UUID conversationId);

    List<Conversation> listRecent(UUID userId, UUID folderId, PageRequest page);

    default List<Conversation> listRecent(UUID userId, UUID folderId, String query, Boolean archived, PageRequest page) {
        return listRecent(userId, folderId, page);
    }

    default Optional<Conversation> update(UUID userId, UUID conversationId, ConversationUpdate patch) {
        throw new UnsupportedOperationException("update not implemented");
    }

    default boolean softDelete(UUID userId, UUID conversationId) {
        throw new UnsupportedOperationException("softDelete not implemented");
    }

    /**
     * Atomically increments {@code conversations.last_seq} and inserts a new message row.
     */
    Message appendMessage(UUID userId, UUID conversationId, UUID runId, MessageRole role, String contentText, String partsJson);

    List<Message> listMessages(UUID userId, UUID conversationId, long afterSeq, int limit);

    default List<Message> listMessagesBefore(UUID userId, UUID conversationId, long beforeSeq, int limit) {
        throw new UnsupportedOperationException("listMessagesBefore not implemented");
    }

    /**
     * Optimistically advances {@code current_epoch} when synchronous compaction completes.
     */
    default boolean advanceEpoch(UUID userId, UUID conversationId, int expectedEpoch, int newEpoch) {
        throw new UnsupportedOperationException("advanceEpoch not implemented");
    }

    /**
     * Monotonically advances {@code last_injected_core_rev} for delta L1 injection.
     */
    default void updateLastInjectedCoreRev(UUID userId, UUID conversationId, long coreRev) {
        throw new UnsupportedOperationException("updateLastInjectedCoreRev not implemented");
    }
}
