package app.maltese.yuki.worker.temporal;

import io.temporal.activity.ActivityInterface;
import io.temporal.activity.ActivityMethod;

@ActivityInterface
public interface ConversationLoopActivities {

    @ActivityMethod
    void markRunStarted(String runId, String conversationId, String userId, String triggerType);

    @ActivityMethod
    StepActivityOutput executeAgentStep(StepActivityInput input);

    @ActivityMethod
    void finishRun(
            String runId,
            String conversationId,
            String userId,
            String status,
            String errorCode,
            String errorMessage);

    @ActivityMethod
    void runManualCompact(String userId, String conversationId);
}
