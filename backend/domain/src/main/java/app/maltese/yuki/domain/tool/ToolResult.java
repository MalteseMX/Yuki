package app.maltese.yuki.domain.tool;

import java.util.List;
import java.util.UUID;

/**
 * Normalized outcome of a single tool invocation.
 */
public record ToolResult(
        String output,
        boolean error,
        List<UUID> inspectAssetIds
) {

    public ToolResult {
        output = output == null ? "" : output;
        inspectAssetIds = inspectAssetIds == null ? List.of() : List.copyOf(inspectAssetIds);
    }

    public static ToolResult ok(String output) {
        return new ToolResult(output, false, List.of());
    }

    public static ToolResult failed(String output) {
        return new ToolResult(output, true, List.of());
    }
}
