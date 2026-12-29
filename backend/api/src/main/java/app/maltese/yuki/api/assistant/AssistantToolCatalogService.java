package app.maltese.yuki.api.assistant;

import app.maltese.yuki.execution.browser.BrowserConfig;
import app.maltese.yuki.execution.mcp.HttpMcpClient;
import app.maltese.yuki.execution.tool.BuiltinToolCatalog;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Read-only application service listing built-in and per-user MCP tools for {@code GET /api/v1/tools}.
 */
public final class AssistantToolCatalogService {

    private final boolean browserEnabled;
    private final boolean ptcEnabled;
    private final HttpMcpClient mcpClient;

    public AssistantToolCatalogService(
            BrowserConfig browserConfig,
            boolean ptcEnabled,
            HttpMcpClient mcpClient) {
        this.browserEnabled = browserConfig != null && browserConfig.enabled();
        this.ptcEnabled = ptcEnabled;
        this.mcpClient = mcpClient;
    }

    public List<AssistantController.ToolSpecView> listTools(UUID userId) {
        List<AssistantController.ToolSpecView> items = new ArrayList<>();
        BuiltinToolCatalog.listSpecs(browserEnabled, ptcEnabled).stream()
                .map(s -> new AssistantController.ToolSpecView(
                        s.name(), s.description(), s.risk().wireValue(), "builtin"))
                .forEach(items::add);
        if (mcpClient != null) {
            mcpClient.listUserToolSpecs(userId).stream()
                    .map(s -> new AssistantController.ToolSpecView(
                            s.name(), s.description(), s.risk().wireValue(), "mcp"))
                    .forEach(items::add);
        }
        return items;
    }
}
