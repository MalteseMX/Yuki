package app.maltese.yuki.domain.tool;

import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.util.List;

/**
 * Validated sub-agent spawn plan returned by {@code spawn_subagent} for the Temporal parent workflow
 * to fan out as {@code SubAgentWorkflow} child workflows.
 */
public record SubAgentSpawnPlan(
        SubAgentSpawnMode mode,
        List<SubAgentTaskSpec> tasks
) {

    public SubAgentSpawnPlan {
        DomainPreconditions.requireNonNull(mode, "mode");
        tasks = tasks == null ? List.of() : List.copyOf(tasks);
        if (tasks.isEmpty()) {
            throw new IllegalArgumentException("tasks must not be empty");
        }
    }
}
