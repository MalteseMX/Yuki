package app.maltese.yuki.domain.tool;

import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.PlatformLimits;

import java.util.Set;
import java.util.UUID;

/**
 * Execution scope passed from {@code agent} into {@code execution}'s {@link ToolDispatcher}.
 */
public record ToolExecContext(
        UUID userId,
        UUID assistantId,
        UUID rootRunId,
        UUID runId,
        int depth,
        int epoch,
        int stepNo,
        UUID toolCallId,
        String agentRole,
        String recentGoal,
        Set<String> allowedTools,
        UUID approvedApprovalId
) {

    public ToolExecContext {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        DomainPreconditions.requireNonNull(rootRunId, "rootRunId");
        DomainPreconditions.requireNonNull(runId, "runId");
        if (depth < 0 || depth > PlatformLimits.MAX_SUBAGENT_DEPTH) {
            throw new IllegalArgumentException(
                    "depth must be in [0, " + PlatformLimits.MAX_SUBAGENT_DEPTH + "]: " + depth);
        }
        DomainPreconditions.requirePositive(epoch, "epoch");
        DomainPreconditions.requireNonNegative(stepNo, "stepNo");
        DomainPreconditions.requireNonNull(toolCallId, "toolCallId");
        agentRole = (agentRole == null || agentRole.isBlank()) ? "main" : agentRole;
        recentGoal = recentGoal == null ? "" : recentGoal;
        allowedTools = allowedTools == null ? Set.of() : Set.copyOf(allowedTools);
    }

    public ToolExecContext(
            UUID userId,
            UUID assistantId,
            UUID rootRunId,
            UUID runId,
            int depth,
            int epoch,
            int stepNo,
            UUID toolCallId,
            String agentRole,
            String recentGoal) {
        this(userId, assistantId, rootRunId, runId, depth, epoch, stepNo, toolCallId,
                agentRole, recentGoal, Set.of(), null);
    }

    public boolean isSubAgent() {
        return depth > 0;
    }

    public boolean hasToolAllowlist() {
        return !allowedTools.isEmpty();
    }

    public ToolExecContext withApprovedApprovalId(UUID approvalId) {
        return new ToolExecContext(
                userId, assistantId, rootRunId, runId, depth, epoch, stepNo, toolCallId,
                agentRole, recentGoal, allowedTools, approvalId);
    }
}
