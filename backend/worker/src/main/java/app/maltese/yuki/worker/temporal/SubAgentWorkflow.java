package app.maltese.yuki.worker.temporal;

import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;

/**
 * Bounded depth=1 child workflow spawned by {@link AssistantLoopWorkflow} for parallel or
 * sequential subtask delegation. Inherits parent cancellation via {@code ParentClosePolicy.REQUEST_CANCEL}.
 */
@WorkflowInterface
public interface SubAgentWorkflow {

    @WorkflowMethod
    SubAgentOutput execute(SubAgentInput input);
}
