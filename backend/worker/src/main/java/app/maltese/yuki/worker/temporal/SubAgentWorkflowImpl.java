package app.maltese.yuki.worker.temporal;

import io.temporal.activity.ActivityCancellationType;
import io.temporal.activity.ActivityOptions;
import io.temporal.common.RetryOptions;
import io.temporal.workflow.Workflow;

import java.time.Duration;

public final class SubAgentWorkflowImpl implements SubAgentWorkflow {

    private final AssistantLoopActivities activities;

    public SubAgentWorkflowImpl() {
        ActivityOptions options = ActivityOptions.newBuilder()
                .setStartToCloseTimeout(Duration.ofMinutes(10))
                .setHeartbeatTimeout(Duration.ofSeconds(30))
                .setCancellationType(ActivityCancellationType.TRY_CANCEL)
                .setRetryOptions(RetryOptions.newBuilder()
                        .setMaximumAttempts(1)
                        .build())
                .build();
        this.activities = Workflow.newActivityStub(AssistantLoopActivities.class, options);
    }

    @Override
    public SubAgentOutput execute(SubAgentInput input) {
        return activities.executeSubAgent(input);
    }
}
