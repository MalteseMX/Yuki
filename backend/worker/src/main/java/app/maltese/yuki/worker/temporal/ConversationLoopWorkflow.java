package app.maltese.yuki.worker.temporal;

import io.temporal.workflow.SignalMethod;
import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;

/**
 * Durable per-conversation Temporal workflow ({@code conversation-loop:{uid}:{convId}})
 * driving the 6-step Agent Loop, buffering mid-loop steering signals, handling cancellation,
 * performing 80-step {@code ContinueAsNew}, and hibernating after 15 minutes idle.
 */
@WorkflowInterface
public interface ConversationLoopWorkflow {

    @WorkflowMethod
    void run(ConversationLoopState initialState);

    @SignalMethod
    void onMessage(ConversationMessageSignal signal);

    @SignalMethod
    void onCancel(String runId);

    @SignalMethod
    void onCompact();
}
