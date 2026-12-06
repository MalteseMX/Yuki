package app.maltese.yuki.domain.agent;

import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.TokenUsage;

import java.time.Instant;
import java.util.UUID;

public record AgentRun(
        UUID id,
        UUID userId,
        UUID conversationId,
        UUID rootRunId,
        UUID parentRunId,
        int depth,
        String agentRole,
        String workflowId,
        TriggerType triggerType,
        AgentRunStatus status,
        int stepCount,
        TokenUsage usage,
        String errorJson,
        Instant startedAt,
        Instant finishedAt
) {

    public AgentRun {
        DomainPreconditions.requireNonNull(id, "id");
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(conversationId, "conversationId");
        DomainPreconditions.requireNonNull(rootRunId, "rootRunId");
        DomainPreconditions.requireNonNegative(depth, "depth");
        agentRole = (agentRole == null || agentRole.isBlank()) ? "main" : agentRole;
        DomainPreconditions.requireNonBlank(workflowId, "workflowId");
        DomainPreconditions.requireNonNull(triggerType, "triggerType");
        DomainPreconditions.requireNonNull(status, "status");
        DomainPreconditions.requireNonNegative(stepCount, "stepCount");
        usage = usage == null ? TokenUsage.ZERO : usage;
        DomainPreconditions.requireNonNull(startedAt, "startedAt");
    }
}
