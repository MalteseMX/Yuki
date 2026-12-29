package app.maltese.yuki.worker.temporal;

import io.temporal.workflow.SignalMethod;
import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;

/**
 * Durable per-assistant Temporal workflow ({@code assistant-loop:{uid}:{assistantId}})
 * driving the 6-step Agent Loop with coalescing window, mid-loop steering signals,
 * cancellation, user approval resume, 80-step {@code ContinueAsNew}, and 15m idle hibernation.
 */
@WorkflowInterface
public interface AssistantLoopWorkflow {

    @WorkflowMethod
    void run(AssistantLoopState initialState);

    @SignalMethod
    void onMessage(AssistantMessageSignal signal);

    @SignalMethod
    void onCancel(String runId);

    @SignalMethod
    void onCompact();

    @SignalMethod
    void onApprovalDecision(ApprovalDecisionSignal decision);

    @SignalMethod
    void onSteering(String text);
}
