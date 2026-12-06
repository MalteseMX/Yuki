package app.maltese.yuki.worker.temporal;

import java.util.UUID;

public final class ConversationWorkflowIds {

    public static final String TASK_QUEUE = "yuki-conversation-loop";

    private ConversationWorkflowIds() {
    }

    public static String conversationLoop(UUID userId, UUID conversationId) {
        return "conversation-loop:" + userId + ":" + conversationId;
    }
}
