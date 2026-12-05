package app.maltese.yuki.domain.tool;

import java.util.List;
import java.util.UUID;

/**
 * Port implemented by {@code execution} and consumed by {@code agent} so loop orchestration
 * stays decoupled from concrete tool implementations.
 */
public interface ToolDispatcher {

    List<ToolSpec> listAvailableTools(UUID userId, String agentRole);

    ToolResult execute(ToolExecContext context, String toolName, String argumentsJson, int callIndexInRun);
}
