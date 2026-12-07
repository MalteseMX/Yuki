package app.maltese.yuki.domain.tool;

/**
 * Concrete executable tool registered into {@link ToolRegistry} inside {@code execution}.
 */
public interface ToolHandler {

    ToolSpec spec();

    ToolResult execute(ToolExecContext context, String argumentsJson);
}
