package app.maltese.yuki.agent.loop;

import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.PlatformLimits;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Input parameters for executing a single cognitive loop step inside {@link AgentLoopEngine}.
 */
public record AgentStepRequest(
        UUID userId,
        UUID assistantId,
        UUID rootRunId,
        UUID runId,
        UUID parentRunId,
        int depth,
        String agentRole,
        String instructions,
        int stepNo,
        int softWarnStep,
        int maxInputTokens,
        double compactRatio,
        int maxOutputTokens,
        List<String> steeringMessages,
        String scheduleNotice,
        String recentGoal,
        int startingToolCallIndex,
        Set<String> allowedTools
) {

    public AgentStepRequest {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        DomainPreconditions.requireNonNull(runId, "runId");
        rootRunId = rootRunId == null ? runId : rootRunId;
        if (depth < 0 || depth > PlatformLimits.MAX_SUBAGENT_DEPTH) {
            throw new IllegalArgumentException(
                    "depth must be in [0, " + PlatformLimits.MAX_SUBAGENT_DEPTH + "]: " + depth);
        }
        agentRole = (agentRole == null || agentRole.isBlank()) ? "main" : agentRole;
        instructions = instructions == null ? "" : instructions;
        DomainPreconditions.requirePositive(stepNo, "stepNo");
        softWarnStep = softWarnStep > 0 ? softWarnStep : PlatformLimits.DEFAULT_SOFT_STEP_WARN;
        maxInputTokens = maxInputTokens > 0 ? maxInputTokens : PlatformLimits.DEFAULT_MAX_INPUT_TOKENS;
        compactRatio = (compactRatio > 0 && compactRatio <= 0.95)
                ? compactRatio
                : PlatformLimits.DEFAULT_COMPACT_RATIO;
        maxOutputTokens = maxOutputTokens > 0 ? maxOutputTokens : 8192;
        steeringMessages = steeringMessages == null ? List.of() : List.copyOf(steeringMessages);
        scheduleNotice = scheduleNotice == null ? "" : scheduleNotice;
        recentGoal = recentGoal == null ? "" : recentGoal;
        DomainPreconditions.requireNonNegative(startingToolCallIndex, "startingToolCallIndex");
        allowedTools = allowedTools == null ? Set.of() : Set.copyOf(allowedTools);
    }

    public AgentStepRequest(
            UUID userId,
            UUID assistantId,
            UUID rootRunId,
            UUID runId,
            UUID parentRunId,
            int depth,
            String agentRole,
            String instructions,
            int stepNo,
            int softWarnStep,
            int maxInputTokens,
            double compactRatio,
            int maxOutputTokens,
            List<String> steeringMessages,
            String scheduleNotice,
            String recentGoal,
            int startingToolCallIndex) {
        this(userId, assistantId, rootRunId, runId, parentRunId, depth, agentRole, instructions,
                stepNo, softWarnStep, maxInputTokens, compactRatio, maxOutputTokens,
                steeringMessages, scheduleNotice, recentGoal, startingToolCallIndex, Set.of());
    }
}
