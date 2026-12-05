package app.maltese.yuki.domain.tool;

import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.util.UUID;

/**
 * Execution scope passed from {@code agent} into {@code execution}'s {@link ToolDispatcher}.
 */
public record ToolExecContext(
        UUID userId,
        UUID conversationId,
        UUID rootRunId,
        UUID runId,
        int epoch,
        int stepNo,
        UUID toolCallId,
        String agentRole,
        String recentGoal
) {

    public ToolExecContext {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(conversationId, "conversationId");
        DomainPreconditions.requireNonNull(rootRunId, "rootRunId");
        DomainPreconditions.requireNonNull(runId, "runId");
        DomainPreconditions.requirePositive(epoch, "epoch");
        DomainPreconditions.requireNonNegative(stepNo, "stepNo");
        DomainPreconditions.requireNonNull(toolCallId, "toolCallId");
        agentRole = (agentRole == null || agentRole.isBlank()) ? "main" : agentRole;
        recentGoal = recentGoal == null ? "" : recentGoal;
    }
}
