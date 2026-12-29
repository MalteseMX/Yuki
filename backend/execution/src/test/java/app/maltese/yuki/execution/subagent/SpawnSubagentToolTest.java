package app.maltese.yuki.execution.subagent;

import app.maltese.yuki.domain.tool.ToolExecContext;
import app.maltese.yuki.domain.tool.ToolResult;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class SpawnSubagentToolTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void rejectsNestedSubAgentSpawning() {
        SpawnSubagentTool tool = new SpawnSubagentTool(MAPPER);
        ToolExecContext subAgentContext = new ToolExecContext(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                1, 1, 1, UUID.randomUUID(), "subagent", "nested work");

        ToolResult result = tool.execute(subAgentContext, "{\"tasks\":[{\"goal\":\"nested\"}]}");
        assertThat(result.error()).isTrue();
    }

    @Test
    void rejectsForbiddenToolsInSubAgentGrantList() {
        SpawnSubagentTool tool = new SpawnSubagentTool(MAPPER);
        UUID runId = UUID.randomUUID();
        ToolExecContext mainContext = new ToolExecContext(
                UUID.randomUUID(), UUID.randomUUID(), runId, runId,
                0, 1, 1, UUID.randomUUID(), "main", "research");

        ToolResult result = tool.execute(
                mainContext,
                "{\"tasks\":[{\"goal\":\"bad\",\"allowedTools\":[\"send_message\"]}]}");
        assertThat(result.error()).isTrue();
    }

    @Test
    void buildsParallelSubAgentExecutionPlanForMainAssistant() {
        SpawnSubagentTool tool = new SpawnSubagentTool(MAPPER);
        UUID runId = UUID.randomUUID();
        ToolExecContext mainContext = new ToolExecContext(
                UUID.randomUUID(), UUID.randomUUID(), runId, runId,
                0, 1, 1, UUID.randomUUID(), "main", "research");

        ToolResult result = tool.execute(
                mainContext,
                "{\"mode\":\"parallel\",\"tasks\":[{\"goal\":\"Topic A\",\"allowedTools\":[\"web_search\"]},{\"goal\":\"Topic B\"}]}");

        assertThat(result.isSpawningSubAgents()).isTrue();
        assertThat(result.subAgentPlan().tasks()).hasSize(2);
    }
}
