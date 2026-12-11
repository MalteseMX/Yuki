package app.maltese.yuki.worker.temporal;

import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;

/**
 * Lightweight Temporal Workflow launched natively by Temporal Schedules
 * ({@code ScheduleActionStartWorkflow}) whenever a user's assistant schedule fires.
 */
@WorkflowInterface
public interface ScheduleTriggerWorkflow {

    @WorkflowMethod
    void fire(String userId, String assistantId, String scheduleId);
}
