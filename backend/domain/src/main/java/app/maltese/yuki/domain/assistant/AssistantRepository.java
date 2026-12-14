package app.maltese.yuki.domain.assistant;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AssistantRepository {

    Assistant create(NewAssistant assistant);

    Optional<Assistant> findById(UUID userId, UUID assistantId);

    List<Assistant> listByUser(UUID userId, Boolean archived);

    Optional<Assistant> update(UUID userId, UUID assistantId, AssistantUpdate patch);

    boolean softDelete(UUID userId, UUID assistantId);

    /**
     * Atomically appends a message (idempotent on {@code (assistant_id, client_msg_id)} when
     * {@code client_msg_id} is provided), increments {@code last_seq}, and updates {@code unread_count}
     * for assistant-sent messages.
     */
    AssistantMessage appendMessage(NewAssistantMessage message);

    /**
     * Associates an existing message with an {@code agent_runs} record after the run has been created.
     */
    Optional<AssistantMessage> attachMessageRunId(UUID messageId, UUID runId);

    List<AssistantMessage> listMessagesAfterSeq(UUID userId, UUID assistantId, long afterSeq, int limit);

    List<AssistantMessage> listMessagesBeforeSeq(UUID userId, UUID assistantId, long beforeSeq, int limit);

    Optional<Assistant> markRead(UUID userId, UUID assistantId, long lastReadSeq);

    boolean advanceEpoch(UUID userId, UUID assistantId, int expectedEpoch, int newEpoch);

    long incrementCoreMemoryRev(UUID userId, UUID assistantId);
}
