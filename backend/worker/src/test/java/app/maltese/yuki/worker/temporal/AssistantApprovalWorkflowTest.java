package app.maltese.yuki.worker.temporal;

import app.maltese.yuki.agent.loop.AgentStepOutcome;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowOptions;
import io.temporal.testing.TestWorkflowEnvironment;
import io.temporal.worker.Worker;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class AssistantApprovalWorkflowTest {

    private TestWorkflowEnvironment testEnv;
    private WorkflowClient client;
    private AssistantLoopActivities activities;

    @BeforeEach
    void setUp() {
        testEnv = TestWorkflowEnvironment.newInstance();
        Worker worker = testEnv.newWorker(AssistantWorkflowIds.TASK_QUEUE);
        activities = mock(AssistantLoopActivities.class, withSettings().withoutAnnotations());
        worker.registerWorkflowImplementationTypes(AssistantLoopWorkflowImpl.class);
        worker.registerActivitiesImplementations(activities);
        client = testEnv.getWorkflowClient();
        testEnv.start();
    }

    @AfterEach
    void tearDown() {
        if (testEnv != null) {
            testEnv.close();
        }
    }

    @Test
    void failsRunWhenApprovedToolActivityExhaustsRetries() {
        String userId = UUID.randomUUID().toString();
        String assistantId = UUID.randomUUID().toString();
        String runId = UUID.randomUUID().toString();
        String approvalId = UUID.randomUUID().toString();
        StepActivityOutput output = new StepActivityOutput(
                AgentStepOutcome.AWAITING_APPROVAL.name(), 1, 1, 1, null, null);
        StepActivityOutput.PendingApprovalPayload pending = new StepActivityOutput.PendingApprovalPayload();
        pending.approvalId = approvalId;
        pending.expiresAtEpochMs = System.currentTimeMillis() + 300_000;
        output.pendingApprovals.add(pending);
        when(activities.executeAgentStep(any())).thenReturn(output);
        doThrow(new IllegalStateException("tool unavailable")).when(activities).resolveApprovalOutcome(any());

        AssistantLoopState state = AssistantLoopState.initial(userId, assistantId);
        state.idleHibernationSeconds = 1;
        state.pendingRuns.add(new AssistantMessageSignal("evt", runId, "msg", "Execute", "user_message", "", 0));
        state.pendingApprovalDecisions.put(approvalId, new ApprovalDecisionSignal(approvalId, "approved", ""));
        AssistantLoopWorkflow workflow = client.newWorkflowStub(
                AssistantLoopWorkflow.class,
                WorkflowOptions.newBuilder()
                        .setTaskQueue(AssistantWorkflowIds.TASK_QUEUE)
                        .setWorkflowId("test-approval-failure-" + UUID.randomUUID())
                        .build());
        WorkflowClient.start(workflow::run, state);
        testEnv.sleep(Duration.ofSeconds(10));

        verify(activities).finishRun(eq(runId), eq(assistantId), eq(userId),
                eq("failed"), eq("STEP_EXECUTION_ERROR"), any());
    }

    @Test
    void suspendsOnPendingApprovalAndResumesUponUserDecisionSignal() {
        String userId = UUID.randomUUID().toString();
        String assistantId = UUID.randomUUID().toString();
        String runId = UUID.randomUUID().toString();
        String approvalId = UUID.randomUUID().toString();

        StepActivityOutput awaitingApproval = new StepActivityOutput(
                AgentStepOutcome.AWAITING_APPROVAL.name(), 1, 1, 1, null, null);
        StepActivityOutput.PendingApprovalPayload pendingApproval = new StepActivityOutput.PendingApprovalPayload();
        pendingApproval.providerCallId = "call_1";
        pendingApproval.approvalId = approvalId;
        pendingApproval.toolCallId = UUID.randomUUID().toString();
        pendingApproval.toolName = "close_account";
        pendingApproval.argumentsJson = "{\"confirm\":true}";
        pendingApproval.argumentsSha256 = "abc";
        pendingApproval.expiresAtEpochMs = System.currentTimeMillis() + 300_000L;
        awaitingApproval.pendingApprovals.add(pendingApproval);

        StepActivityOutput completed = new StepActivityOutput(
                AgentStepOutcome.COMPLETED.name(), 2, 1, 0, null, null);

        when(activities.executeAgentStep(any())).thenReturn(awaitingApproval, completed);

        AssistantLoopState initialState = AssistantLoopState.initial(userId, assistantId);
        initialState.idleHibernationSeconds = 3;
        initialState.pendingRuns.add(
                new AssistantMessageSignal("evt1", runId, "m1", "Close my account", "user_message", "", 0));

        AssistantLoopWorkflow workflow = client.newWorkflowStub(
                AssistantLoopWorkflow.class,
                WorkflowOptions.newBuilder()
                        .setTaskQueue(AssistantWorkflowIds.TASK_QUEUE)
                        .setWorkflowId("test-approval-" + UUID.randomUUID())
                        .build());
        WorkflowClient.start(workflow::run, initialState);

        testEnv.sleep(Duration.ofSeconds(1));
        workflow.onApprovalDecision(new ApprovalDecisionSignal(approvalId, "approved", "Proceed"));
        testEnv.sleep(Duration.ofSeconds(10));

        ArgumentCaptor<ApprovalResolutionInput> resolutionCaptor =
                ArgumentCaptor.forClass(ApprovalResolutionInput.class);
        verify(activities, times(1)).resolveApprovalOutcome(resolutionCaptor.capture());
        assertThat(resolutionCaptor.getValue().approvalId).isEqualTo(approvalId);
        assertThat(resolutionCaptor.getValue().decision).isEqualTo("approved");
        verify(activities, times(2)).executeAgentStep(any());
        verify(activities, times(1)).finishRun(eq(runId), eq(assistantId), eq(userId), eq("completed"), any(), any());
    }
}
