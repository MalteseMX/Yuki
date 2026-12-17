package app.maltese.yuki.execution.subagent;

import app.maltese.yuki.domain.shared.JsonObject;
import app.maltese.yuki.domain.tool.ProgramAccess;
import app.maltese.yuki.domain.tool.SubAgentSpawnMode;
import app.maltese.yuki.domain.tool.SubAgentSpawnPlan;
import app.maltese.yuki.domain.tool.SubAgentTaskSpec;
import app.maltese.yuki.domain.tool.ToolExecContext;
import app.maltese.yuki.domain.tool.ToolHandler;
import app.maltese.yuki.domain.tool.ToolResult;
import app.maltese.yuki.domain.tool.ToolRisk;
import app.maltese.yuki.domain.tool.ToolSpec;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Spawns one or more bounded depth=1 sub-agents executed by Temporal {@code SubAgentWorkflow}
 * child workflows. Enforces {@code maxDepth = 1} and hard-forbids {@code send_message},
 * {@code core_memory_upsert}, {@code core_memory_delete}, {@code memory_graph_upsert},
 * {@code memory_graph_invalidate}, {@code memory_record_episode}, and recursive
 * {@code spawn_subagent}.
 */
public final class SpawnSubagentTool implements ToolHandler {

    public static final String TOOL_NAME = "spawn_subagent";
    public static final int MAX_TASKS_PER_SPAWN = 5;

    public static final Set<String> FORBIDDEN_TOOLS = Set.of(
            "send_message",
            "core_memory_upsert",
            "core_memory_delete",
            "memory_graph_upsert",
            "memory_graph_invalidate",
            "memory_record_episode",
            TOOL_NAME);

    private static final ToolSpec SPEC = new ToolSpec(
            TOOL_NAME,
            "Delegate one or more focused subtasks to temporary depth=1 sub-agents running in parallel "
                    + "or sequentially. Sub-agents cannot message the user or mutate long-term memory.",
            new JsonObject("""
                    {
                      "type": "object",
                      "properties": {
                        "mode": { "type": "string", "enum": ["parallel", "sequential"] },
                        "tasks": {
                          "type": "array",
                          "items": {
                            "type": "object",
                            "properties": {
                              "taskId": { "type": "string" },
                              "goal": { "type": "string" },
                              "systemPrompt": { "type": "string" },
                              "allowedTools": { "type": "array", "items": { "type": "string" } },
                              "maxSteps": { "type": "integer" }
                            },
                            "required": ["goal"]
                          }
                        }
                      },
                      "required": ["tasks"]
                    }
                    """),
            ToolRisk.SAFE,
            ProgramAccess.NONE);

    private final ObjectMapper mapper;

    public SpawnSubagentTool(ObjectMapper mapper) {
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
    }

    @Override
    public ToolSpec spec() {
        return SPEC;
    }

    @Override
    public ToolResult execute(ToolExecContext context, String argumentsJson) {
        if (context.isSubAgent()) {
            return ToolResult.failed("Sub-agents cannot spawn nested sub-agents (maxDepth=1 enforced).");
        }
        JsonNode root = mapper.readTree(argumentsJson);
        SubAgentSpawnMode mode = SubAgentSpawnMode.fromWire(
                root.has("mode") && !root.get("mode").isNull() ? root.get("mode").asString() : "parallel");

        JsonNode tasksNode = root.get("tasks");
        if (tasksNode == null || !tasksNode.isArray() || tasksNode.isEmpty()) {
            return ToolResult.failed("tasks must be a non-empty array");
        }
        if (tasksNode.size() > MAX_TASKS_PER_SPAWN) {
            return ToolResult.failed("Cannot spawn more than " + MAX_TASKS_PER_SPAWN + " sub-agents per call");
        }

        List<SubAgentTaskSpec> tasks = new ArrayList<>(tasksNode.size());
        int idx = 0;
        for (JsonNode t : tasksNode) {
            idx++;
            String goal = t.has("goal") && !t.get("goal").isNull() ? t.get("goal").asString().trim() : "";
            if (goal.isBlank()) {
                return ToolResult.failed("tasks[" + (idx - 1) + "].goal must not be blank");
            }
            String taskId = t.has("taskId") && !t.get("taskId").isNull() && !t.get("taskId").asString().isBlank()
                    ? t.get("taskId").asString().trim()
                    : "subtask-" + idx;
            String sysPrompt = t.has("systemPrompt") && !t.get("systemPrompt").isNull()
                    ? t.get("systemPrompt").asString()
                    : "";
            int maxSteps = t.has("maxSteps") && t.get("maxSteps").isNumber() ? t.get("maxSteps").asInt() : 6;

            List<String> allowed = new ArrayList<>();
            if (t.has("allowedTools") && t.get("allowedTools").isArray()) {
                for (JsonNode toolNode : t.get("allowedTools")) {
                    String toolName = toolNode.asString().trim();
                    if (FORBIDDEN_TOOLS.contains(toolName)) {
                        return ToolResult.failed("Forbidden tool in sub-agent allowedTools: " + toolName);
                    }
                    if (!toolName.isBlank()) {
                        allowed.add(toolName);
                    }
                }
            }
            tasks.add(new SubAgentTaskSpec(taskId, goal, sysPrompt, allowed, maxSteps));
        }

        return ToolResult.spawnSubAgents(new SubAgentSpawnPlan(mode, tasks));
    }
}
