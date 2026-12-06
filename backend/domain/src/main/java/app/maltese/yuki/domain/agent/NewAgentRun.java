package app.maltese.yuki.domain.agent;

import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.util.UUID;

public record NewAgentRun(
        UUID id,
        UUID userId,
        UUID conversationId,
        UUID rootRunId,
        UUID parentRunId,
        int depth,
        String agentRole,
        String workflowId,
        TriggerType triggerType
) {

    public NewAgentRun {
        DomainPreconditions.requireNonNull(id, "id");
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(conversationId, "conversationId");
        rootRunId = rootRunId == null ? id : rootRunId;
        DomainPreconditions.requireNonNegative(depth, "depth");
        agentRole = (agentRole == null || agentRole.isBlank()) ? "main" : agentRole;
        DomainPreconditions.requireNonBlank(workflowId, "workflowId");
        DomainPreconditions.requireNonNull(triggerType, "triggerType");
    }
}
