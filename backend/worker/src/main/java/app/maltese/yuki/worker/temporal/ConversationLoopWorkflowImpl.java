package app.maltese.yuki.worker.temporal;

import app.maltese.yuki.agent.loop.AgentStepOutcome;
import app.maltese.yuki.domain.agent.AgentRunStatus;
import io.temporal.activity.ActivityOptions;
import io.temporal.common.RetryOptions;
import io.temporal.workflow.Workflow;
import org.slf4j.Logger;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * Deterministic Temporal implementation of {@link ConversationLoopWorkflow}.
 */
public final class ConversationLoopWorkflowImpl implements ConversationLoopWorkflow {

    private static final Logger log = Workflow.getLogger(ConversationLoopWorkflowImpl.class);

    private ConversationLoopState state;
    private final ConversationLoopActivities activities;

    public ConversationLoopWorkflowImpl() {
        ActivityOptions options = ActivityOptions.newBuilder()
                .setStartToCloseTimeout(Duration.ofMinutes(15))
                .setHeartbeatTimeout(Duration.ofSeconds(30))
                .setRetryOptions(RetryOptions.newBuilder()
                        .setMaximumAttempts(2)
                        .setInitialInterval(Duration.ofSeconds(1))
                        .setBackoffCoefficient(2.0)
                        .build())
                .build();
        this.activities = Workflow.newActivityStub(ConversationLoopActivities.class, options);
    }

    @Override
    public void run(ConversationLoopState initialState) {
        this.state = initialState == null ? new ConversationLoopState() : initialState;
        int stepsInCurrentExecution = 0;
        int maxStepsPerExecution = state.stepsBeforeContinueAsNew > 0
                ? state.stepsBeforeContinueAsNew
                : ConversationLoopState.DEFAULT_STEPS_BEFORE_CONTINUE_AS_NEW;
        Duration idleTimeout = Duration.ofSeconds(state.idleHibernationSeconds > 0
                ? state.idleHibernationSeconds
                : ConversationLoopState.DEFAULT_IDLE_HIBERNATION_SECONDS);

        while (true) {
            while (!state.cancelledPendingRunIds.isEmpty()) {
                String cancelledId = state.cancelledPendingRunIds.remove(0);
                activities.finishRun(
                        cancelledId,
                        state.conversationId,
                        state.userId,
                        AgentRunStatus.CANCELLED.wireValue(),
                        "RUN_CANCELLED",
                        "Cancelled before execution");
            }

            if (state.compactRequested && state.activeRunId == null) {
                state.compactRequested = false;
                activities.runManualCompact(state.userId, state.conversationId);
            }

            if (state.activeRunId == null) {
                if (state.pendingRuns.isEmpty()) {
                    boolean wokeUp = Workflow.await(
                            idleTimeout,
                            () -> !state.pendingRuns.isEmpty()
                                    || !state.cancelledPendingRunIds.isEmpty()
                                    || state.compactRequested);
                    if (!wokeUp
                            && state.pendingRuns.isEmpty()
                            && state.cancelledPendingRunIds.isEmpty()
                            && !state.compactRequested) {
                        log.info("ConversationLoopWorkflow hibernating after idle timeout: conv={}",
                                state.conversationId);
                        return;
                    }
                    continue;
                }

                ConversationMessageSignal next = state.pendingRuns.remove(0);
                state.activeRunId = next.runId;
                state.activeTriggerType = next.triggerType == null ? "user_message" : next.triggerType;
                state.activeGoal = next.text == null ? "" : next.text;
                state.activeScheduleNotice = next.scheduleNotice == null ? "" : next.scheduleNotice;
                state.stepNo = 1;
                state.toolCallsExecuted = 0;
                state.cancelRequestedRunId = null;
                activities.markRunStarted(
                        state.activeRunId, state.conversationId, state.userId, state.activeTriggerType);
            }

            // Execute steps for activeRunId until terminal outcome or ContinueAsNew boundary.
            while (state.activeRunId != null) {
                if (isCurrentRunCancelled()) {
                    finishActiveRun(AgentRunStatus.CANCELLED, "RUN_CANCELLED", "Cancelled by user signal");
                    break;
                }

                if (stepsInCurrentExecution >= maxStepsPerExecution) {
                    log.info("ConversationLoopWorkflow continuing as new after {} steps: conv={} run={}",
                            stepsInCurrentExecution, state.conversationId, state.activeRunId);
                    Workflow.continueAsNew(state);
                    return;
                }

                List<String> steeringBatch = drainSteering();
                StepActivityInput input = new StepActivityInput();
                input.userId = state.userId;
                input.conversationId = state.conversationId;
                input.rootRunId = state.activeRunId;
                input.runId = state.activeRunId;
                input.agentRole = "main";
                input.stepNo = state.stepNo;
                input.steeringMessages = steeringBatch;
                input.scheduleNotice = state.stepNo == 1 ? state.activeScheduleNotice : "";
                input.recentGoal = state.activeGoal;
                input.startingToolCallIndex = state.toolCallsExecuted;

                StepActivityOutput output;
                try {
                    output = activities.executeAgentStep(input);
                } catch (RuntimeException ex) {
                    finishActiveRun(AgentRunStatus.FAILED, "STEP_EXECUTION_ERROR", ex.getMessage());
                    break;
                }

                stepsInCurrentExecution++;
                state.toolCallsExecuted += Math.max(0, output.toolCallsExecuted);

                AgentStepOutcome outcome = AgentStepOutcome.valueOf(output.outcome);
                if (isCurrentRunCancelled() || outcome == AgentStepOutcome.CANCELLED) {
                    finishActiveRun(AgentRunStatus.CANCELLED, "RUN_CANCELLED", "Cancelled during execution");
                    break;
                }
                if (outcome == AgentStepOutcome.CONTINUE_TOOL_LOOP) {
                    state.stepNo++;
                    continue;
                }
                if (outcome == AgentStepOutcome.COMPLETED && !state.pendingSteering.isEmpty()) {
                    // User sent mid-loop steering while the model was finishing; run another step to honor it.
                    state.stepNo++;
                    continue;
                }

                finishActiveRun(outcome.toTerminalStatus(), output.errorCode, output.errorMessage);
            }
        }
    }

    @Override
    public void onMessage(ConversationMessageSignal signal) {
        if (signal == null || state == null) {
            return;
        }
        boolean sameRunAsActive = state.activeRunId != null;
        boolean sameRunAsPending = signal.runId != null && state.pendingRuns.stream()
                .anyMatch(p -> signal.runId.equals(p.runId));
        if (sameRunAsActive || sameRunAsPending) {
            if (signal.text != null && !signal.text.isBlank()) {
                state.pendingSteering.add(signal.text);
            }
        } else {
            state.pendingRuns.add(signal);
        }
    }

    @Override
    public void onCancel(String runId) {
        if (state == null) {
            return;
        }
        if (runId == null || runId.isBlank() || runId.equals(state.activeRunId)) {
            state.cancelRequestedRunId = state.activeRunId;
        } else {
            boolean removed = state.pendingRuns.removeIf(sig -> runId.equals(sig.runId));
            if (removed) {
                state.cancelledPendingRunIds.add(runId);
            }
        }
    }

    @Override
    public void onCompact() {
        if (state != null) {
            state.compactRequested = true;
        }
    }

    private boolean isCurrentRunCancelled() {
        return state.activeRunId != null && state.activeRunId.equals(state.cancelRequestedRunId);
    }

    private List<String> drainSteering() {
        if (state.pendingSteering.isEmpty()) {
            return List.of();
        }
        List<String> drained = new ArrayList<>(state.pendingSteering);
        state.pendingSteering.clear();
        return drained;
    }

    private void finishActiveRun(AgentRunStatus status, String errorCode, String errorMessage) {
        String finishedRunId = state.activeRunId;
        activities.finishRun(
                finishedRunId,
                state.conversationId,
                state.userId,
                status.wireValue(),
                errorCode,
                errorMessage);
        state.activeRunId = null;
        state.activeTriggerType = null;
        state.activeGoal = null;
        state.activeScheduleNotice = null;
        state.stepNo = 0;
        state.toolCallsExecuted = 0;
        state.pendingSteering.clear();
        state.cancelRequestedRunId = null;
    }
}
