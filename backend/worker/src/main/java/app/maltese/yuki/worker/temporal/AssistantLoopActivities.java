package app.maltese.yuki.worker.temporal;

import io.temporal.activity.ActivityInterface;
import io.temporal.activity.ActivityMethod;

import java.util.List;

@ActivityInterface
public interface AssistantLoopActivities {

    @ActivityMethod
    void markRunStarted(String runId, String assistantId, String userId, String triggerType);

    @ActivityMethod
    StepActivityOutput executeAgentStep(StepActivityInput input);

    @ActivityMethod
    void resolveApprovalOutcome(ApprovalResolutionInput input);

    @ActivityMethod
    SubAgentOutput executeSubAgent(SubAgentInput input);

    @ActivityMethod
    void recordSubAgentResults(
            String userId,
            String assistantId,
            String runId,
            int epoch,
            int stepNo,
            String providerCallId,
            List<SubAgentOutput> outputs);

    @ActivityMethod
    void finishRun(
            String runId,
            String assistantId,
            String userId,
            String status,
            String errorCode,
            String errorMessage);

    @ActivityMethod
    void runManualCompact(String userId, String assistantId);
}
