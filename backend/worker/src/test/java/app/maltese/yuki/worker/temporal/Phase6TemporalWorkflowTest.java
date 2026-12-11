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
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class Phase6TemporalWorkflowTest {

    private TestWorkflowEnvironment testEnv;
    private Worker worker;
    private WorkflowClient client;
    private AssistantLoopActivities activities;

    @BeforeEach
    void setUp() {
        testEnv = TestWorkflowEnvironment.newInstance();
        worker = testEnv.newWorker(AssistantWorkflowIds.TASK_QUEUE);
        activities = mock(AssistantLoopActivities.class, withSettings().withoutAnnotations());
        worker.registerWorkflowImplementationTypes(
                AssistantLoopWorkflowImpl.class,
                SubAgentWorkflowImpl.class);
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
    void approvalEscalationSuspendsWorkflowAndResumesUponUserSignal() {
        String userId = UUID.randomUUID().toString();
        String assistantId = UUID.randomUUID().toString();
        String runId = UUID.randomUUID().toString();
        String approvalId = UUID.randomUUID().toString();

        StepActivityOutput step1 = new StepActivityOutput(
                AgentStepOutcome.AWAITING_APPROVAL.name(), 1, 1, 1, null, null);
        StepActivityOutput.PendingApprovalPayload p = new StepActivityOutput.PendingApprovalPayload();
        p.providerCallId = "call_1";
        p.approvalId = approvalId;
        p.toolCallId = UUID.randomUUID().toString();
        p.toolName = "close_account";
        p.argumentsJson = "{\"confirm\":true}";
        p.argumentsSha256 = "abc";
        p.expiresAtEpochMs = System.currentTimeMillis() + 300_000L;
        step1.pendingApprovals.add(p);

        StepActivityOutput step2 = new StepActivityOutput(
                AgentStepOutcome.COMPLETED.name(), 2, 1, 0, null, null);

        when(activities.executeAgentStep(any())).thenReturn(step1, step2);

        AssistantLoopState init = AssistantLoopState.initial(userId, assistantId);
        init.idleHibernationSeconds = 3;
        init.pendingRuns.add(new AssistantMessageSignal("evt1", runId, "m1", "Close my account", "user_message", "", 0));

        AssistantLoopWorkflow wf = client.newWorkflowStub(
                AssistantLoopWorkflow.class,
                WorkflowOptions.newBuilder()
                        .setTaskQueue(AssistantWorkflowIds.TASK_QUEUE)
                        .setWorkflowId("test-approval-" + UUID.randomUUID())
                        .build());
        WorkflowClient.start(wf::run, init);

        // Advance virtual time slightly so workflow enters Workflow.await on approval
        testEnv.sleep(Duration.ofSeconds(1));
        wf.onApprovalDecision(new ApprovalDecisionSignal(approvalId, "approved", "Proceed"));

        // Let workflow finish step 2 and hibernate
        testEnv.sleep(Duration.ofSeconds(10));

        ArgumentCaptor<ApprovalResolutionInput> cap = ArgumentCaptor.forClass(ApprovalResolutionInput.class);
        verify(activities, times(1)).resolveApprovalOutcome(cap.capture());
        assertThat(cap.getValue().approvalId).isEqualTo(approvalId);
        assertThat(cap.getValue().decision).isEqualTo("approved");
        verify(activities, times(2)).executeAgentStep(any());
        verify(activities, times(1)).finishRun(eq(runId), eq(assistantId), eq(userId), eq("completed"), any(), any());
    }

    @Test
    void parallelSubAgentSpawnFansOutChildWorkflowsAndAggregatesResults() {
        String userId = UUID.randomUUID().toString();
        String assistantId = UUID.randomUUID().toString();
        String runId = UUID.randomUUID().toString();

        StepActivityOutput step1 = new StepActivityOutput(
                AgentStepOutcome.SPAWN_SUBAGENTS.name(), 1, 1, 1, null, null);
        StepActivityOutput.PendingSubAgentPayload sp = new StepActivityOutput.PendingSubAgentPayload();
        sp.providerCallId = "call_spawn";
        sp.toolCallId = UUID.randomUUID().toString();
        sp.mode = "parallel";

        StepActivityOutput.SubAgentTaskPayload t1 = new StepActivityOutput.SubAgentTaskPayload();
        t1.taskId = "t1";
        t1.goal = "Research A";
        t1.allowedTools = List.of("web_search");
        StepActivityOutput.SubAgentTaskPayload t2 = new StepActivityOutput.SubAgentTaskPayload();
        t2.taskId = "t2";
        t2.goal = "Research B";
        t2.allowedTools = List.of("web_search");
        sp.tasks = List.of(t1, t2);
        step1.pendingSubAgentSpawn = sp;

        StepActivityOutput step2 = new StepActivityOutput(
                AgentStepOutcome.COMPLETED.name(), 2, 1, 0, null, null);

        when(activities.executeAgentStep(any())).thenReturn(step1, step2);
        when(activities.executeSubAgent(any(SubAgentInput.class))).thenAnswer(inv -> {
            SubAgentInput in = inv.getArgument(0);
            return new SubAgentOutput(in.taskId, UUID.randomUUID().toString(), true,
                    "Findings for " + in.goal, "", 2, null, null);
        });

        AssistantLoopState init = AssistantLoopState.initial(userId, assistantId);
        init.idleHibernationSeconds = 3;
        init.pendingRuns.add(new AssistantMessageSignal("evt2", runId, "m2", "Compare A and B", "user_message", "", 0));

        AssistantLoopWorkflow wf = client.newWorkflowStub(
                AssistantLoopWorkflow.class,
                WorkflowOptions.newBuilder()
                        .setTaskQueue(AssistantWorkflowIds.TASK_QUEUE)
                        .setWorkflowId("test-subagent-" + UUID.randomUUID())
                        .build());
        WorkflowClient.start(wf::run, init);

        testEnv.sleep(Duration.ofSeconds(10));

        verify(activities, times(2)).executeSubAgent(any(SubAgentInput.class));
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<SubAgentOutput>> resultsCap = ArgumentCaptor.forClass(List.class);
        verify(activities, times(1)).recordSubAgentResults(
                eq(userId), eq(assistantId), eq(runId), eq(1), eq(1), eq("call_spawn"), resultsCap.capture());
        assertThat(resultsCap.getValue()).hasSize(2);
        assertThat(resultsCap.getValue()).extracting(o -> o.summary)
                .containsExactlyInAnyOrder("Findings for Research A", "Findings for Research B");
        verify(activities, times(1)).finishRun(eq(runId), eq(assistantId), eq(userId), eq("completed"), any(), any());
    }
}
