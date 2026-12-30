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
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class SubAgentFanOutWorkflowTest {

    private TestWorkflowEnvironment testEnv;
    private WorkflowClient client;
    private AssistantLoopActivities activities;

    @BeforeEach
    void setUp() {
        testEnv = TestWorkflowEnvironment.newInstance();
        Worker worker = testEnv.newWorker(AssistantWorkflowIds.TASK_QUEUE);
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
    @SuppressWarnings("unchecked")
    void fansOutParallelChildWorkflowsAndAggregatesSummariesToParentRun() {
        String userId = UUID.randomUUID().toString();
        String assistantId = UUID.randomUUID().toString();
        String runId = UUID.randomUUID().toString();

        StepActivityOutput spawnStep = new StepActivityOutput(
                AgentStepOutcome.SPAWN_SUBAGENTS.name(), 1, 1, 1, null, null);
        StepActivityOutput.PendingSubAgentPayload spawnPayload = new StepActivityOutput.PendingSubAgentPayload();
        spawnPayload.providerCallId = "call_spawn";
        spawnPayload.toolCallId = UUID.randomUUID().toString();
        spawnPayload.mode = "parallel";

        StepActivityOutput.SubAgentTaskPayload taskA = new StepActivityOutput.SubAgentTaskPayload();
        taskA.taskId = "t1";
        taskA.goal = "Research A";
        taskA.allowedTools = List.of("web_search");
        StepActivityOutput.SubAgentTaskPayload taskB = new StepActivityOutput.SubAgentTaskPayload();
        taskB.taskId = "t2";
        taskB.goal = "Research B";
        taskB.allowedTools = List.of("web_search");
        spawnPayload.tasks = List.of(taskA, taskB);
        spawnStep.pendingSubAgentSpawn = spawnPayload;

        StepActivityOutput completed = new StepActivityOutput(
                AgentStepOutcome.COMPLETED.name(), 2, 1, 0, null, null);

        when(activities.executeAgentStep(any())).thenReturn(spawnStep, completed);
        when(activities.executeSubAgent(any(SubAgentInput.class))).thenAnswer(invocation -> {
            SubAgentInput input = invocation.getArgument(0);
            return new SubAgentOutput(input.taskId, UUID.randomUUID().toString(), true,
                    "Findings for " + input.goal, "", 2, null, null);
        });

        AssistantLoopState initialState = AssistantLoopState.initial(userId, assistantId);
        initialState.idleHibernationSeconds = 3;
        initialState.pendingRuns.add(
                new AssistantMessageSignal("evt2", runId, "m2", "Compare A and B", "user_message", "", 0));

        AssistantLoopWorkflow workflow = client.newWorkflowStub(
                AssistantLoopWorkflow.class,
                WorkflowOptions.newBuilder()
                        .setTaskQueue(AssistantWorkflowIds.TASK_QUEUE)
                        .setWorkflowId("test-subagent-" + UUID.randomUUID())
                        .build());
        WorkflowClient.start(workflow::run, initialState);

        testEnv.sleep(Duration.ofSeconds(10));

        verify(activities, times(2)).executeSubAgent(any(SubAgentInput.class));
        ArgumentCaptor<List<SubAgentOutput>> resultsCaptor = ArgumentCaptor.forClass(List.class);
        verify(activities, times(1)).recordSubAgentResults(
                eq(userId), eq(assistantId), eq(runId), eq(1), eq(1), eq("call_spawn"), resultsCaptor.capture());
        assertThat(resultsCaptor.getValue())
                .hasSize(2)
                .extracting(output -> output.summary)
                .containsExactlyInAnyOrder("Findings for Research A", "Findings for Research B");
        verify(activities, times(1)).finishRun(eq(runId), eq(assistantId), eq(userId), eq("completed"), any(), any());
    }

    @Test
    void failsParentRunWhenChildActivityExhaustsRetries() {
        String userId = UUID.randomUUID().toString();
        String assistantId = UUID.randomUUID().toString();
        String runId = UUID.randomUUID().toString();
        StepActivityOutput spawn = new StepActivityOutput(
                AgentStepOutcome.SPAWN_SUBAGENTS.name(), 1, 1, 1, null, null);
        spawn.pendingSubAgentSpawn = new StepActivityOutput.PendingSubAgentPayload();
        spawn.pendingSubAgentSpawn.providerCallId = "call_spawn";
        StepActivityOutput.SubAgentTaskPayload task = new StepActivityOutput.SubAgentTaskPayload();
        task.taskId = "failing-task";
        spawn.pendingSubAgentSpawn.tasks = List.of(task);
        when(activities.executeAgentStep(any())).thenReturn(spawn);
        when(activities.executeSubAgent(any())).thenThrow(new IllegalStateException("child unavailable"));

        AssistantLoopState state = AssistantLoopState.initial(userId, assistantId);
        state.idleHibernationSeconds = 1;
        state.pendingRuns.add(new AssistantMessageSignal("evt", runId, "msg", "Research", "user_message", "", 0));
        AssistantLoopWorkflow workflow = client.newWorkflowStub(
                AssistantLoopWorkflow.class,
                WorkflowOptions.newBuilder()
                        .setTaskQueue(AssistantWorkflowIds.TASK_QUEUE)
                        .setWorkflowId("test-child-failure-" + UUID.randomUUID())
                        .build());
        WorkflowClient.start(workflow::run, state);
        testEnv.sleep(Duration.ofSeconds(10));

        verify(activities).finishRun(eq(runId), eq(assistantId), eq(userId),
                eq("failed"), eq("STEP_EXECUTION_ERROR"), any());
    }
}
