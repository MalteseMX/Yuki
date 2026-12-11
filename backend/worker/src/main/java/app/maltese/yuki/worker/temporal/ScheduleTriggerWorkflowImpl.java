package app.maltese.yuki.worker.temporal;

import io.temporal.activity.ActivityOptions;
import io.temporal.common.RetryOptions;
import io.temporal.workflow.Workflow;

import java.time.Duration;

public final class ScheduleTriggerWorkflowImpl implements ScheduleTriggerWorkflow {

    private final ScheduleTriggerActivities activities;

    public ScheduleTriggerWorkflowImpl() {
        ActivityOptions options = ActivityOptions.newBuilder()
                .setStartToCloseTimeout(Duration.ofMinutes(2))
                .setRetryOptions(RetryOptions.newBuilder()
                        .setMaximumAttempts(3)
                        .setInitialInterval(Duration.ofSeconds(1))
                        .setBackoffCoefficient(2.0)
                        .build())
                .build();
        this.activities = Workflow.newActivityStub(ScheduleTriggerActivities.class, options);
    }

    @Override
    public void fire(String userId, String assistantId, String scheduleId) {
        activities.fireSchedule(userId, assistantId, scheduleId);
    }
}
