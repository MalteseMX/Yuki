package app.maltese.yuki.worker.temporal;

import app.maltese.yuki.agent.loop.AgentStepOutcome;
import io.temporal.client.BatchRequest;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowOptions;
import io.temporal.testing.TestWorkflowEnvironment;
import io.temporal.worker.Worker;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class AssistantLoopWorkflowTest {

    private TestWorkflowEnvironment testEnv;
    private Worker worker;
    private WorkflowClient client;

    @BeforeEach
    void setUp() {
        testEnv = TestWorkflowEnvironment.newInstance();
        worker = testEnv.newWorker(AssistantWorkflowIds.TASK_QUEUE);
        worker.registerWorkflowImplementationTypes(AssistantLoopWorkflowImpl.class);
        client = testEnv.getWorkflowClient();
    }

    @AfterEach
    void tearDown() {
        testEnv.close();
    }

    @Test
    void workflowHandlesSteeringContinueAsNewAndIdleHibernation() throws Exception {
        AtomicInteger stepCalls = new AtomicInteger();
        List<List<String>> seenSteering = Collections.synchronizedList(new ArrayList<>());
        AtomicReference<String> finishedStatus = new AtomicReference<>();

        worker.registerActivitiesImplementations(new AssistantLoopActivities() {
            @Override
            public void markRunStarted(String runId, String assistantId, String userId, String triggerType) {
            }

            @Override
            public StepActivityOutput executeAgentStep(StepActivityInput input) {
                int call = stepCalls.incrementAndGet();
                seenSteering.add(List.copyOf(input.steeringMessages));
                // Steps 1 & 2 continue tool loop (triggering ContinueAsNew after 2 steps), step 3 completes.
                if (call <= 2) {
                    return new StepActivityOutput(AgentStepOutcome.CONTINUE_TOOL_LOOP.name(), input.stepNo, 1, 1, null, null);
                }
                return new StepActivityOutput(AgentStepOutcome.COMPLETED.name(), input.stepNo, 1, 0, null, null);
            }

            @Override
            public void finishRun(String runId, String assistantId, String userId, String status, String errorCode, String errorMessage) {
                finishedStatus.set(status);
            }

            @Override
            public void runManualCompact(String userId, String assistantId) {
            }

            @Override
            public void resolveApprovalOutcome(ApprovalResolutionInput input) {
            }

            @Override
            public SubAgentOutput executeSubAgent(SubAgentInput input) {
                return new SubAgentOutput(input.taskId, "", true, "", "", 0, null, null);
            }

            @Override
            public void recordSubAgentResults(String userId, String assistantId, String runId,
                                              int epoch, int stepNo, String providerCallId, List<SubAgentOutput> outputs) {
            }
        });
        testEnv.start();

        UUID userId = UUID.randomUUID();
        UUID assistantId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        String wfId = AssistantWorkflowIds.assistantLoop(userId, assistantId);

        AssistantLoopState state = AssistantLoopState.initial(userId.toString(), assistantId.toString());
        state.stepsBeforeContinueAsNew = 2;
        state.idleHibernationSeconds = 15L * 60L;

        AssistantLoopWorkflow stub = client.newWorkflowStub(
                AssistantLoopWorkflow.class,
                WorkflowOptions.newBuilder()
                        .setWorkflowId(wfId)
                        .setTaskQueue(AssistantWorkflowIds.TASK_QUEUE)
                        .build());

        AssistantMessageSignal initialMsg = new AssistantMessageSignal(
                UUID.randomUUID().toString(), runId.toString(), UUID.randomUUID().toString(),
                "Plan my week", "user_message", "", 0);

        CompletableFuture<Void> execution = CompletableFuture.runAsync(() ->
                WorkflowClient.start(stub::run, state));
        execution.get(5, TimeUnit.SECONDS);

        stub.onMessage(initialMsg);
        stub.onMessage(new AssistantMessageSignal(
                UUID.randomUUID().toString(), runId.toString(), UUID.randomUUID().toString(),
                "Keep mornings free", "user_message", "", 0));

        testEnv.sleep(Duration.ofMinutes(20));

        assertThat(stepCalls.get()).isGreaterThanOrEqualTo(3);
        assertThat(finishedStatus.get()).isEqualTo("completed");
        assertThat(seenSteering.stream().flatMap(List::stream).toList())
                .contains("Keep mornings free");
    }

    @Test
    void workflowHonorsCancelSignal() {
        AtomicReference<String> finishedStatus = new AtomicReference<>();

        worker.registerActivitiesImplementations(new AssistantLoopActivities() {
            @Override
            public void markRunStarted(String runId, String assistantId, String userId, String triggerType) {
            }

            @Override
            public StepActivityOutput executeAgentStep(StepActivityInput input) {
                return new StepActivityOutput(AgentStepOutcome.CANCELLED.name(), input.stepNo, 1, 0, "RUN_CANCELLED", "cancelled");
            }

            @Override
            public void finishRun(String runId, String assistantId, String userId, String status, String errorCode, String errorMessage) {
                finishedStatus.set(status);
            }

            @Override
            public void runManualCompact(String userId, String assistantId) {
            }

            @Override
            public void resolveApprovalOutcome(ApprovalResolutionInput input) {
            }

            @Override
            public SubAgentOutput executeSubAgent(SubAgentInput input) {
                return new SubAgentOutput(input.taskId, "", true, "", "", 0, null, null);
            }

            @Override
            public void recordSubAgentResults(String userId, String assistantId, String runId,
                                              int epoch, int stepNo, String providerCallId, List<SubAgentOutput> outputs) {
            }
        });
        testEnv.start();

        UUID userId = UUID.randomUUID();
        UUID assistantId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        AssistantLoopState state = AssistantLoopState.initial(userId.toString(), assistantId.toString());
        state.idleHibernationSeconds = 30;

        AssistantLoopWorkflow stub = client.newWorkflowStub(
                AssistantLoopWorkflow.class,
                WorkflowOptions.newBuilder()
                        .setWorkflowId(AssistantWorkflowIds.assistantLoop(userId, assistantId))
                        .setTaskQueue(AssistantWorkflowIds.TASK_QUEUE)
                        .build());

        WorkflowClient.start(stub::run, state);
        stub.onMessage(new AssistantMessageSignal(
                UUID.randomUUID().toString(), runId.toString(), UUID.randomUUID().toString(),
                "Long task", "user_message", "", 0));
        stub.onCancel(runId.toString());

        testEnv.sleep(Duration.ofMinutes(2));
        assertThat(finishedStatus.get()).isEqualTo("cancelled");
    }

    @Test
    void workflowProcessesInitialMessageDeliveredViaSignalWithStart() {
        AtomicInteger stepCalls = new AtomicInteger();
        AtomicReference<String> seenGoal = new AtomicReference<>();
        AtomicReference<String> finishedStatus = new AtomicReference<>();

        worker.registerActivitiesImplementations(new AssistantLoopActivities() {
            @Override
            public void markRunStarted(String runId, String assistantId, String userId, String triggerType) {
            }

            @Override
            public StepActivityOutput executeAgentStep(StepActivityInput input) {
                stepCalls.incrementAndGet();
                seenGoal.set(input.recentGoal);
                return new StepActivityOutput(AgentStepOutcome.COMPLETED.name(), input.stepNo, 1, 0, null, null);
            }

            @Override
            public void finishRun(String runId, String assistantId, String userId, String status, String errorCode, String errorMessage) {
                finishedStatus.set(status);
            }

            @Override
            public void runManualCompact(String userId, String assistantId) {
            }

            @Override
            public void resolveApprovalOutcome(ApprovalResolutionInput input) {
            }

            @Override
            public SubAgentOutput executeSubAgent(SubAgentInput input) {
                return new SubAgentOutput(input.taskId, "", true, "", "", 0, null, null);
            }

            @Override
            public void recordSubAgentResults(String userId, String assistantId, String runId,
                                              int epoch, int stepNo, String providerCallId, List<SubAgentOutput> outputs) {
            }
        });
        testEnv.start();

        UUID userId = UUID.randomUUID();
        UUID assistantId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        AssistantLoopState state = AssistantLoopState.initial(userId.toString(), assistantId.toString());
        state.idleHibernationSeconds = 30;

        AssistantLoopWorkflow stub = client.newWorkflowStub(
                AssistantLoopWorkflow.class,
                WorkflowOptions.newBuilder()
                        .setWorkflowId(AssistantWorkflowIds.assistantLoop(userId, assistantId))
                        .setTaskQueue(AssistantWorkflowIds.TASK_QUEUE)
                        .build());

        AssistantMessageSignal signal = new AssistantMessageSignal(
                UUID.randomUUID().toString(), runId.toString(), UUID.randomUUID().toString(),
                "Hello via signalWithStart", "user_message", "", 1500);

        BatchRequest batch = client.newSignalWithStartRequest();
        batch.add(stub::run, state);
        batch.add(stub::onMessage, signal);
        client.signalWithStart(batch);

        testEnv.sleep(Duration.ofSeconds(10));
        assertThat(stepCalls.get()).isEqualTo(1);
        assertThat(seenGoal.get()).isEqualTo("Hello via signalWithStart");
        assertThat(finishedStatus.get()).isEqualTo("completed");
    }

    @Test
    void onSteeringInjectsIntoActiveRunWithoutStartingNewRunWhenIdle() {
        AtomicInteger stepCalls = new AtomicInteger();
        List<String> capturedSteering = java.util.Collections.synchronizedList(new java.util.ArrayList<>());

        worker.registerActivitiesImplementations(new AssistantLoopActivities() {
            @Override
            public void markRunStarted(String runId, String assistantId, String userId, String triggerType) {
            }

            @Override
            public StepActivityOutput executeAgentStep(StepActivityInput input) {
                int call = stepCalls.incrementAndGet();
                if (input.steeringMessages != null) {
                    capturedSteering.addAll(input.steeringMessages);
                }
                if (call == 1) {
                    return new StepActivityOutput(AgentStepOutcome.CONTINUE_TOOL_LOOP.name(), input.stepNo, 1, 1, null, null);
                }
                return new StepActivityOutput(AgentStepOutcome.COMPLETED.name(), input.stepNo, 1, 0, null, null);
            }

            @Override
            public void finishRun(String runId, String assistantId, String userId, String status, String errorCode, String errorMessage) {
            }

            @Override
            public void runManualCompact(String userId, String assistantId) {
            }

            @Override
            public void resolveApprovalOutcome(ApprovalResolutionInput input) {
            }

            @Override
            public SubAgentOutput executeSubAgent(SubAgentInput input) {
                return new SubAgentOutput(input.taskId, "", true, "", "", 0, null, null);
            }

            @Override
            public void recordSubAgentResults(String userId, String assistantId, String runId,
                                              int epoch, int stepNo, String providerCallId, List<SubAgentOutput> outputs) {
            }
        });
        testEnv.start();

        UUID userId = UUID.randomUUID();
        UUID assistantId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        AssistantLoopState state = AssistantLoopState.initial(userId.toString(), assistantId.toString());
        state.idleHibernationSeconds = 30;

        AssistantLoopWorkflow stub = client.newWorkflowStub(
                AssistantLoopWorkflow.class,
                WorkflowOptions.newBuilder()
                        .setWorkflowId(AssistantWorkflowIds.assistantLoop(userId, assistantId))
                        .setTaskQueue(AssistantWorkflowIds.TASK_QUEUE)
                        .build());

        WorkflowClient.start(stub::run, state);
        // Steering while idle should NOT trigger a run.
        stub.onSteering("Ignored while idle");
        testEnv.sleep(Duration.ofSeconds(2));
        assertThat(stepCalls.get()).isZero();

        // Start a run, then inject browser-takeover steering mid-run.
        stub.onMessage(new AssistantMessageSignal(
                UUID.randomUUID().toString(), runId.toString(), UUID.randomUUID().toString(),
                "Browse website", "user_message", "", 0));
        stub.onSteering("[Browser control interrupted by user]");
        testEnv.sleep(Duration.ofSeconds(10));

        assertThat(stepCalls.get()).isGreaterThanOrEqualTo(2);
        assertThat(capturedSteering).contains("[Browser control interrupted by user]");
    }
}
