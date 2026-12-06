package app.maltese.yuki.worker.dispatch;

import app.maltese.yuki.worker.temporal.ConversationMessageSignal;

import java.util.UUID;

/**
 * Dispatches conversation lifecycle commands into Temporal {@code ConversationLoopWorkflow}.
 */
public interface ConversationWorkflowDispatcher {

    void signalWithStartMessage(UUID userId, UUID conversationId, ConversationMessageSignal signal);

    void signalCancel(UUID userId, UUID conversationId, UUID runId);

    void signalCompact(UUID userId, UUID conversationId);
}
