package app.maltese.yuki.worker.dispatch;

import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.worker.temporal.ApprovalDecisionSignal;
import app.maltese.yuki.worker.temporal.AssistantLoopState;
import app.maltese.yuki.worker.temporal.AssistantLoopWorkflow;
import app.maltese.yuki.worker.temporal.AssistantMessageSignal;
import app.maltese.yuki.worker.temporal.AssistantWorkflowIds;
import io.temporal.client.BatchRequest;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowNotFoundException;
import io.temporal.client.WorkflowOptions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.UUID;

/**
 * Temporal {@link WorkflowClient} implementation executing atomic {@code SignalWithStart}
 * for {@code assistant-loop:{uid}:{assistantId}}.
 */
public final class TemporalAssistantDispatcher implements AssistantWorkflowDispatcher {

    private static final Logger log = LoggerFactory.getLogger(TemporalAssistantDispatcher.class);

    private final WorkflowClient workflowClient;

    public TemporalAssistantDispatcher(WorkflowClient workflowClient) {
        this.workflowClient = DomainPreconditions.requireNonNull(workflowClient, "workflowClient");
    }

    @Override
    public void signalWithStartMessage(UUID userId, UUID assistantId, AssistantMessageSignal signal) {
        String wfId = AssistantWorkflowIds.assistantLoop(userId, assistantId);
        AssistantLoopWorkflow wf = newStub(wfId);
        BatchRequest request = workflowClient.newSignalWithStartRequest();
        request.add(wf::run, AssistantLoopState.initial(userId.toString(), assistantId.toString()));
        request.add(wf::onMessage, signal);
        workflowClient.signalWithStart(request);
    }

    @Override
    public void signalCancel(UUID userId, UUID assistantId, UUID runId) {
        String wfId = AssistantWorkflowIds.assistantLoop(userId, assistantId);
        try {
            AssistantLoopWorkflow wf = workflowClient.newWorkflowStub(AssistantLoopWorkflow.class, wfId);
            wf.onCancel(runId == null ? "" : runId.toString());
        } catch (WorkflowNotFoundException ignored) {
            log.debug("Workflow {} not running when cancel signal arrived for run {}", wfId, runId);
        }
    }

    @Override
    public void signalCompact(UUID userId, UUID assistantId) {
        String wfId = AssistantWorkflowIds.assistantLoop(userId, assistantId);
        AssistantLoopWorkflow wf = newStub(wfId);
        BatchRequest request = workflowClient.newSignalWithStartRequest();
        request.add(wf::run, AssistantLoopState.initial(userId.toString(), assistantId.toString()));
        request.add(wf::onCompact);
        workflowClient.signalWithStart(request);
    }

    @Override
    public void signalApprovalDecision(UUID userId, UUID assistantId, ApprovalDecisionSignal decision) {
        String wfId = AssistantWorkflowIds.assistantLoop(userId, assistantId);
        try {
            AssistantLoopWorkflow wf = workflowClient.newWorkflowStub(AssistantLoopWorkflow.class, wfId);
            wf.onApprovalDecision(decision);
        } catch (WorkflowNotFoundException ignored) {
            log.debug("Workflow {} not running when approval decision arrived for {}",
                    wfId, decision == null ? null : decision.approvalId);
        }
    }

    @Override
    public void signalSteering(UUID userId, UUID assistantId, String text) {
        if (text == null || text.isBlank()) {
            return;
        }
        String wfId = AssistantWorkflowIds.assistantLoop(userId, assistantId);
        try {
            AssistantLoopWorkflow wf = workflowClient.newWorkflowStub(AssistantLoopWorkflow.class, wfId);
            wf.onSteering(text);
        } catch (WorkflowNotFoundException ignored) {
            log.debug("Workflow {} not running when steering signal arrived", wfId);
        }
    }

    private AssistantLoopWorkflow newStub(String workflowId) {
        return workflowClient.newWorkflowStub(
                AssistantLoopWorkflow.class,
                WorkflowOptions.newBuilder()
                        .setWorkflowId(workflowId)
                        .setTaskQueue(AssistantWorkflowIds.TASK_QUEUE)
                        .build());
    }
}
