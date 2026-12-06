package app.maltese.yuki.worker.dispatch;

import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.worker.temporal.ConversationLoopState;
import app.maltese.yuki.worker.temporal.ConversationLoopWorkflow;
import app.maltese.yuki.worker.temporal.ConversationMessageSignal;
import app.maltese.yuki.worker.temporal.ConversationWorkflowIds;
import io.temporal.client.BatchRequest;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowNotFoundException;
import io.temporal.client.WorkflowOptions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.UUID;

/**
 * Temporal {@link WorkflowClient} implementation executing atomic {@code SignalWithStart}
 * for {@code conversation-loop:{uid}:{convId}}.
 */
public final class TemporalConversationDispatcher implements ConversationWorkflowDispatcher {

    private static final Logger log = LoggerFactory.getLogger(TemporalConversationDispatcher.class);

    private final WorkflowClient workflowClient;

    public TemporalConversationDispatcher(WorkflowClient workflowClient) {
        this.workflowClient = DomainPreconditions.requireNonNull(workflowClient, "workflowClient");
    }

    @Override
    public void signalWithStartMessage(UUID userId, UUID conversationId, ConversationMessageSignal signal) {
        String wfId = ConversationWorkflowIds.conversationLoop(userId, conversationId);
        ConversationLoopWorkflow wf = newStub(wfId);
        BatchRequest request = workflowClient.newSignalWithStartRequest();
        request.add(wf::run, ConversationLoopState.initial(userId.toString(), conversationId.toString()));
        request.add(wf::onMessage, signal);
        workflowClient.signalWithStart(request);
    }

    @Override
    public void signalCancel(UUID userId, UUID conversationId, UUID runId) {
        String wfId = ConversationWorkflowIds.conversationLoop(userId, conversationId);
        try {
            ConversationLoopWorkflow wf = workflowClient.newWorkflowStub(ConversationLoopWorkflow.class, wfId);
            wf.onCancel(runId == null ? "" : runId.toString());
        } catch (WorkflowNotFoundException ignored) {
            log.debug("Workflow {} not running when cancel signal arrived for run {}", wfId, runId);
        }
    }

    @Override
    public void signalCompact(UUID userId, UUID conversationId) {
        String wfId = ConversationWorkflowIds.conversationLoop(userId, conversationId);
        ConversationLoopWorkflow wf = newStub(wfId);
        BatchRequest request = workflowClient.newSignalWithStartRequest();
        request.add(wf::run, ConversationLoopState.initial(userId.toString(), conversationId.toString()));
        request.add(wf::onCompact);
        workflowClient.signalWithStart(request);
    }

    private ConversationLoopWorkflow newStub(String workflowId) {
        return workflowClient.newWorkflowStub(
                ConversationLoopWorkflow.class,
                WorkflowOptions.newBuilder()
                        .setWorkflowId(workflowId)
                        .setTaskQueue(ConversationWorkflowIds.TASK_QUEUE)
                        .build());
    }
}
