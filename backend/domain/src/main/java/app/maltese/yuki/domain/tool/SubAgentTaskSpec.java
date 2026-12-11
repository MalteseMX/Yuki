package app.maltese.yuki.domain.tool;

import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.util.List;

/**
 * Single sub-agent task specification emitted by {@code spawn_subagent}.
 */
public record SubAgentTaskSpec(
        String taskId,
        String goal,
        String systemPrompt,
        List<String> allowedTools,
        int maxSteps
) {

    public SubAgentTaskSpec {
        DomainPreconditions.requireNonBlank(taskId, "taskId");
        DomainPreconditions.requireNonBlank(goal, "goal");
        systemPrompt = systemPrompt == null ? "" : systemPrompt;
        allowedTools = allowedTools == null ? List.of() : List.copyOf(allowedTools);
        maxSteps = Math.max(1, Math.min(20, maxSteps <= 0 ? 8 : maxSteps));
    }
}
