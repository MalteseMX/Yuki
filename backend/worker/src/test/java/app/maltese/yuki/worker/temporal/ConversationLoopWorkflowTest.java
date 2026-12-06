package app.maltese.yuki.worker.temporal;

import app.maltese.yuki.agent.loop.AgentStepOutcome;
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

class ConversationLoopWorkflowTest {

    private TestWorkflowEnvironment testEnv;
    private Worker worker;
    private WorkflowClient client;

    @BeforeEach
    void setUp() {
        testEnv = TestWorkflowEnvironment.newInstance();
        worker = testEnv.newWorker(ConversationWorkflowIds.TASK_QUEUE);
        worker.registerWorkflowImplementationTypes(ConversationLoopWorkflowImpl.class);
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

        worker.registerActivitiesImplementations(new ConversationLoopActivities() {
            @Override
            public void markRunStarted(String runId, String conversationId, String userId, String triggerType) {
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
            public void finishRun(String runId, String conversationId, String userId, String status, String errorCode, String errorMessage) {
                finishedStatus.set(status);
            }

            @Override
            public void runManualCompact(String userId, String conversationId) {
            }
        });
        testEnv.start();

        UUID userId = UUID.randomUUID();
        UUID convId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        String wfId = ConversationWorkflowIds.conversationLoop(userId, convId);

        ConversationLoopState state = ConversationLoopState.initial(userId.toString(), convId.toString());
        state.stepsBeforeContinueAsNew = 2; // exercise ContinueAsNew between step 2 and step 3
        state.idleHibernationSeconds = 15L * 60L;

        ConversationLoopWorkflow stub = client.newWorkflowStub(
                ConversationLoopWorkflow.class,
                WorkflowOptions.newBuilder()
                        .setWorkflowId(wfId)
                        .setTaskQueue(ConversationWorkflowIds.TASK_QUEUE)
                        .build());

        ConversationMessageSignal initialMsg = new ConversationMessageSignal(
                UUID.randomUUID().toString(), runId.toString(), UUID.randomUUID().toString(),
                "Plan my week", "user_message", "");

        CompletableFuture<Void> execution = CompletableFuture.runAsync(() ->
                WorkflowClient.start(stub::run, state));
        execution.get(5, TimeUnit.SECONDS);

        stub.onMessage(initialMsg);
        // Send a mid-loop steering signal while the run is active or transitioning.
        stub.onMessage(new ConversationMessageSignal(
                UUID.randomUUID().toString(), runId.toString(), UUID.randomUUID().toString(),
                "Keep mornings free", "user_message", ""));

        // Fast-forward virtual clock past the 15-minute idle hibernation timeout so workflow finishes cleanly.
        testEnv.sleep(Duration.ofMinutes(20));

        assertThat(stepCalls.get()).isGreaterThanOrEqualTo(3);
        assertThat(finishedStatus.get()).isEqualTo("completed");
        assertThat(seenSteering.stream().flatMap(List::stream).toList())
                .contains("Keep mornings free");
    }

    @Test
    void workflowHonorsCancelSignal() {
        AtomicReference<String> finishedStatus = new AtomicReference<>();

        worker.registerActivitiesImplementations(new ConversationLoopActivities() {
            @Override
            public void markRunStarted(String runId, String conversationId, String userId, String triggerType) {
            }

            @Override
            public StepActivityOutput executeAgentStep(StepActivityInput input) {
                return new StepActivityOutput(AgentStepOutcome.CANCELLED.name(), input.stepNo, 1, 0, "RUN_CANCELLED", "cancelled");
            }

            @Override
            public void finishRun(String runId, String conversationId, String userId, String status, String errorCode, String errorMessage) {
                finishedStatus.set(status);
            }

            @Override
            public void runManualCompact(String userId, String conversationId) {
            }
        });
        testEnv.start();

        UUID userId = UUID.randomUUID();
        UUID convId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        ConversationLoopState state = ConversationLoopState.initial(userId.toString(), convId.toString());
        state.idleHibernationSeconds = 30;

        ConversationLoopWorkflow stub = client.newWorkflowStub(
                ConversationLoopWorkflow.class,
                WorkflowOptions.newBuilder()
                        .setWorkflowId(ConversationWorkflowIds.conversationLoop(userId, convId))
                        .setTaskQueue(ConversationWorkflowIds.TASK_QUEUE)
                        .build());

        WorkflowClient.start(stub::run, state);
        stub.onMessage(new ConversationMessageSignal(
                UUID.randomUUID().toString(), runId.toString(), UUID.randomUUID().toString(),
                "Long task", "user_message", ""));
        stub.onCancel(runId.toString());

        testEnv.sleep(Duration.ofMinutes(2));
        assertThat(finishedStatus.get()).isEqualTo("cancelled");
    }
}
