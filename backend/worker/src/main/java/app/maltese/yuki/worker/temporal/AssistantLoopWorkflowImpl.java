package app.maltese.yuki.worker.temporal;

import app.maltese.yuki.agent.loop.AgentStepOutcome;
import app.maltese.yuki.domain.agent.AgentRunStatus;
import io.temporal.activity.ActivityOptions;
import io.temporal.api.enums.v1.ParentClosePolicy;
import io.temporal.common.RetryOptions;
import io.temporal.failure.ActivityFailure;
import io.temporal.failure.ChildWorkflowFailure;
import io.temporal.workflow.Async;
import io.temporal.workflow.CancellationScope;
import io.temporal.workflow.ChildWorkflowCancellationType;
import io.temporal.workflow.ChildWorkflowOptions;
import io.temporal.workflow.Promise;
import io.temporal.workflow.Workflow;
import org.slf4j.Logger;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * Deterministic Temporal implementation of {@link AssistantLoopWorkflow}.
 */
public final class AssistantLoopWorkflowImpl implements AssistantLoopWorkflow {

    private static final Logger log = Workflow.getLogger(AssistantLoopWorkflowImpl.class);

    private AssistantLoopState state = new AssistantLoopState();
    private boolean initialized;
    private final List<String> preRunCancelSignals = new ArrayList<>();
    private final AssistantLoopActivities activities;

    public AssistantLoopWorkflowImpl() {
        ActivityOptions options = ActivityOptions.newBuilder()
                .setStartToCloseTimeout(Duration.ofMinutes(15))
                .setHeartbeatTimeout(Duration.ofSeconds(30))
                .setRetryOptions(RetryOptions.newBuilder()
                        .setMaximumAttempts(2)
                        .setInitialInterval(Duration.ofSeconds(1))
                        .setBackoffCoefficient(2.0)
                        .build())
                .build();
        this.activities = Workflow.newActivityStub(AssistantLoopActivities.class, options);
    }

    @Override
    public void run(AssistantLoopState initialState) {
        AssistantLoopState buffered = this.state;
        this.state = initialState == null ? new AssistantLoopState() : initialState;
        this.initialized = true;
        if (buffered != null) {
            for (AssistantMessageSignal sig : buffered.pendingRuns) {
                onMessage(sig);
            }
            for (String steer : buffered.pendingSteering) {
                if (steer != null && !steer.isBlank()) {
                    this.state.pendingSteering.add(steer);
                }
            }
            if (buffered.compactRequested) {
                this.state.compactRequested = true;
            }
            if (!buffered.pendingApprovalDecisions.isEmpty()) {
                this.state.pendingApprovalDecisions.putAll(buffered.pendingApprovalDecisions);
            }
        }
        if (!preRunCancelSignals.isEmpty()) {
            List<String> queuedCancels = new ArrayList<>(preRunCancelSignals);
            preRunCancelSignals.clear();
            for (String cancelRunId : queuedCancels) {
                onCancel(cancelRunId);
            }
        }
        int stepsInCurrentExecution = 0;
        int maxStepsPerExecution = state.stepsBeforeContinueAsNew > 0
                ? state.stepsBeforeContinueAsNew
                : AssistantLoopState.DEFAULT_STEPS_BEFORE_CONTINUE_AS_NEW;
        Duration idleTimeout = Duration.ofSeconds(state.idleHibernationSeconds > 0
                ? state.idleHibernationSeconds
                : AssistantLoopState.DEFAULT_IDLE_HIBERNATION_SECONDS);

        while (true) {
            while (!state.cancelledPendingRunIds.isEmpty()) {
                String cancelledId = state.cancelledPendingRunIds.remove(0);
                activities.finishRun(
                        cancelledId,
                        state.assistantId,
                        state.userId,
                        AgentRunStatus.CANCELLED.wireValue(),
                        "RUN_CANCELLED",
                        "Cancelled before execution");
            }

            if (state.compactRequested && state.activeRunId == null) {
                state.compactRequested = false;
                activities.runManualCompact(state.userId, state.assistantId);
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
                        log.info("AssistantLoopWorkflow hibernating after idle timeout: assistant={}",
                                state.assistantId);
                        return;
                    }
                    continue;
                }

                AssistantMessageSignal next = state.pendingRuns.remove(0);
                if (next.coalesceMs > 0) {
                    Workflow.sleep(Duration.ofMillis(next.coalesceMs));
                }
                state.activeRunId = next.runId;
                state.activeTriggerType = next.triggerType == null ? "user_message" : next.triggerType;
                state.activeGoal = next.text == null ? "" : next.text;
                state.activeScheduleNotice = next.scheduleNotice == null ? "" : next.scheduleNotice;
                state.stepNo = 1;
                state.toolCallsExecuted = 0;
                state.cancelRequestedRunId = null;
                activities.markRunStarted(
                        state.activeRunId, state.assistantId, state.userId, state.activeTriggerType);
            }

            // Execute steps for activeRunId until terminal outcome or ContinueAsNew boundary.
            while (state.activeRunId != null) {
                if (isCurrentRunCancelled()) {
                    finishActiveRun(AgentRunStatus.CANCELLED, "RUN_CANCELLED", "Cancelled by user signal");
                    break;
                }

                if (stepsInCurrentExecution >= maxStepsPerExecution) {
                    log.info("AssistantLoopWorkflow continuing as new after {} steps: assistant={} run={}",
                            stepsInCurrentExecution, state.assistantId, state.activeRunId);
                    Workflow.continueAsNew(state);
                    return;
                }

                List<String> steeringBatch = drainSteering();
                StepActivityInput input = new StepActivityInput();
                input.userId = state.userId;
                input.assistantId = state.assistantId;
                input.rootRunId = state.activeRunId;
                input.runId = state.activeRunId;
                input.depth = 0;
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
                try {
                    if (outcome == AgentStepOutcome.AWAITING_APPROVAL) {
                        boolean cancelledWhileWaiting = handlePendingApprovals(output);
                        if (cancelledWhileWaiting || isCurrentRunCancelled()) {
                            finishActiveRun(AgentRunStatus.CANCELLED, "RUN_CANCELLED", "Cancelled while awaiting approval");
                            break;
                        }
                        state.stepNo++;
                        continue;
                    }
                    if (outcome == AgentStepOutcome.SPAWN_SUBAGENTS && output.pendingSubAgentSpawn != null) {
                        boolean cancelledDuringSubAgents = handleSubAgentSpawn(output);
                        if (cancelledDuringSubAgents || isCurrentRunCancelled()) {
                            finishActiveRun(AgentRunStatus.CANCELLED, "RUN_CANCELLED", "Cancelled while running sub-agents");
                            break;
                        }
                        state.stepNo++;
                        continue;
                    }
                } catch (ActivityFailure | ChildWorkflowFailure ex) {
                    finishActiveRun(AgentRunStatus.FAILED, "STEP_EXECUTION_ERROR", ex.getMessage());
                    break;
                }
                if (outcome == AgentStepOutcome.CONTINUE_TOOL_LOOP) {
                    state.stepNo++;
                    continue;
                }
                if (outcome == AgentStepOutcome.COMPLETED && !state.pendingSteering.isEmpty()) {
                    state.stepNo++;
                    continue;
                }

                finishActiveRun(outcome.toTerminalStatus(), output.errorCode, output.errorMessage);
            }
        }
    }

    @Override
    public void onMessage(AssistantMessageSignal signal) {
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
        if (!initialized) {
            preRunCancelSignals.add(runId);
            return;
        }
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

    @Override
    public void onApprovalDecision(ApprovalDecisionSignal decision) {
        if (state == null || decision == null || decision.approvalId == null || decision.approvalId.isBlank()) {
            return;
        }
        state.pendingApprovalDecisions.put(decision.approvalId, decision);
    }

    @Override
    public void onSteering(String text) {
        if (state == null || text == null || text.isBlank()) {
            return;
        }
        if (state.activeRunId != null || !state.pendingRuns.isEmpty()) {
            state.pendingSteering.add(text.trim());
        }
    }

    private boolean handlePendingApprovals(StepActivityOutput output) {
        if (output.pendingApprovals == null || output.pendingApprovals.isEmpty()) {
            return false;
        }
        int idx = 0;
        for (StepActivityOutput.PendingApprovalPayload pending : output.pendingApprovals) {
            long nowMs = Workflow.currentTimeMillis();
            long remainingMs = pending.expiresAtEpochMs > 0
                    ? Math.max(1_000L, Math.min(600_000L, pending.expiresAtEpochMs - nowMs))
                    : 300_000L;

            boolean woken = Workflow.await(
                    Duration.ofMillis(remainingMs),
                    () -> state.pendingApprovalDecisions.containsKey(pending.approvalId) || isCurrentRunCancelled());

            if (isCurrentRunCancelled()) {
                return true;
            }

            ApprovalDecisionSignal sig = state.pendingApprovalDecisions.remove(pending.approvalId);
            ApprovalResolutionInput res = new ApprovalResolutionInput();
            res.userId = state.userId;
            res.assistantId = state.assistantId;
            res.rootRunId = state.activeRunId;
            res.runId = state.activeRunId;
            res.epoch = output.epoch;
            res.stepNo = output.stepNo;
            res.approvalId = pending.approvalId;
            res.toolCallId = pending.toolCallId;
            res.providerCallId = pending.providerCallId;
            res.toolName = pending.toolName;
            res.argumentsJson = pending.argumentsJson;
            res.recentGoal = state.activeGoal;
            res.callIndex = state.toolCallsExecuted + (idx++);
            if (woken && sig != null) {
                res.decision = sig.decision;
                res.comment = sig.comment;
            } else {
                res.decision = "expired";
                res.comment = "Approval timed out";
            }
            activities.resolveApprovalOutcome(res);
        }
        return false;
    }

    private boolean handleSubAgentSpawn(StepActivityOutput output) {
        StepActivityOutput.PendingSubAgentPayload spawn = output.pendingSubAgentSpawn;
        List<SubAgentOutput> results = new ArrayList<>();
        boolean[] finished = { false };
        RuntimeException[] failure = { null };

        CancellationScope scope = Workflow.newCancellationScope(() -> {
            try {
                if ("sequential".equalsIgnoreCase(spawn.mode)) {
                    int i = 0;
                    for (StepActivityOutput.SubAgentTaskPayload task : spawn.tasks) {
                        if (isCurrentRunCancelled()) {
                            return;
                        }
                        SubAgentWorkflow child = newSubAgentChild(output.stepNo, i++, task.taskId);
                        results.add(child.execute(toSubAgentInput(output.epoch, task)));
                    }
                } else {
                    List<Promise<SubAgentOutput>> promises = new ArrayList<>(spawn.tasks.size());
                    int i = 0;
                    for (StepActivityOutput.SubAgentTaskPayload task : spawn.tasks) {
                        SubAgentWorkflow child = newSubAgentChild(output.stepNo, i++, task.taskId);
                        SubAgentInput childInput = toSubAgentInput(output.epoch, task);
                        promises.add(Async.function(child::execute, childInput));
                    }
                    Promise.allOf(promises).get();
                    for (Promise<SubAgentOutput> p : promises) {
                        results.add(p.get());
                    }
                }
            } catch (RuntimeException ex) {
                failure[0] = ex;
            } finally {
                finished[0] = true;
            }
        });

        Async.procedure(scope::run);
        Workflow.await(() -> finished[0] || isCurrentRunCancelled());
        if (isCurrentRunCancelled() && !finished[0]) {
            scope.cancel("Parent run cancelled");
            Workflow.await(() -> finished[0]);
            return true;
        }
        if (failure[0] != null && !isCurrentRunCancelled()) {
            throw failure[0];
        }

        if (isCurrentRunCancelled()) {
            return true;
        }
        activities.recordSubAgentResults(
                state.userId, state.assistantId, state.activeRunId,
                output.epoch, output.stepNo, spawn.providerCallId, results);
        return false;
    }

    private SubAgentWorkflow newSubAgentChild(int stepNo, int index, String taskId) {
        String childWfId = "subagent:" + state.activeRunId + ":s" + stepNo + ":" + index + ":" + taskId;
        ChildWorkflowOptions opts = ChildWorkflowOptions.newBuilder()
                .setWorkflowId(childWfId)
                .setTaskQueue(AssistantWorkflowIds.TASK_QUEUE)
                .setParentClosePolicy(ParentClosePolicy.PARENT_CLOSE_POLICY_REQUEST_CANCEL)
                .setCancellationType(ChildWorkflowCancellationType.WAIT_CANCELLATION_COMPLETED)
                .build();
        return Workflow.newChildWorkflowStub(SubAgentWorkflow.class, opts);
    }

    private SubAgentInput toSubAgentInput(int epoch, StepActivityOutput.SubAgentTaskPayload task) {
        SubAgentInput in = new SubAgentInput();
        in.userId = state.userId;
        in.assistantId = state.assistantId;
        in.rootRunId = state.activeRunId;
        in.parentRunId = state.activeRunId;
        in.parentEpoch = Math.max(1, epoch);
        in.taskId = task.taskId;
        in.goal = task.goal;
        in.systemPrompt = task.systemPrompt;
        in.allowedTools = task.allowedTools == null ? new ArrayList<>() : new ArrayList<>(task.allowedTools);
        in.maxSteps = task.maxSteps;
        return in;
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
                state.assistantId,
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
