package app.maltese.yuki.domain.tool;

import java.util.Set;

/**
 * Single source of truth for tools permanently forbidden to ephemeral depth=1 sub-agents.
 * Shared across {@code execution} ({@code SpawnSubagentTool}) and {@code agent} ({@code AgentLoopEngine}).
 */
public final class SubAgentToolPolicy {

    public static final Set<String> FORBIDDEN_TOOLS = Set.of(
            "send_message",
            "core_memory_upsert",
            "core_memory_delete",
            "memory_graph_upsert",
            "memory_graph_invalidate",
            "memory_record_episode",
            "spawn_subagent");

    private SubAgentToolPolicy() {
    }

    public static boolean isForbidden(String toolName) {
        return toolName != null && FORBIDDEN_TOOLS.contains(toolName);
    }
}
