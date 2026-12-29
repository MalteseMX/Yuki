package app.maltese.yuki.worker.temporal;

import app.maltese.yuki.common.workflow.WorkflowIds;

import java.util.UUID;

public final class AssistantWorkflowIds {

    public static final String TASK_QUEUE = "yuki-assistant-loop";

    private AssistantWorkflowIds() {
    }

    public static String assistantLoop(UUID userId, UUID assistantId) {
        return WorkflowIds.assistantLoop(userId, assistantId);
    }
}
