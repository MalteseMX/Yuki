package app.maltese.yuki.api.assistant;

import app.maltese.yuki.domain.browser.BrowserProvider;
import app.maltese.yuki.execution.browser.BrowserConfig;
import app.maltese.yuki.execution.mcp.HttpMcpClient;
import app.maltese.yuki.execution.tool.BuiltinToolCatalog;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/**
 * Read-only application service listing built-in and per-user MCP tools for {@code GET /api/v1/tools}.
 */
public final class AssistantToolCatalogService {

    private final BooleanSupplier browserEnabledSupplier;
    private final boolean ptcEnabled;
    private final HttpMcpClient mcpClient;

    public AssistantToolCatalogService(
            BrowserConfig browserConfig,
            boolean ptcEnabled,
            HttpMcpClient mcpClient) {
        boolean staticEnabled = browserConfig != null && browserConfig.enabled();
        this.browserEnabledSupplier = () -> staticEnabled;
        this.ptcEnabled = ptcEnabled;
        this.mcpClient = mcpClient;
    }

    public AssistantToolCatalogService(
            BrowserProvider browserProvider,
            boolean ptcEnabled,
            HttpMcpClient mcpClient) {
        this.browserEnabledSupplier = () -> browserProvider != null && browserProvider.isEnabled();
        this.ptcEnabled = ptcEnabled;
        this.mcpClient = mcpClient;
    }

    public List<AssistantController.ToolSpecView> listTools(UUID userId) {
        List<AssistantController.ToolSpecView> items = new ArrayList<>();
        BuiltinToolCatalog.listSpecs(browserEnabledSupplier.getAsBoolean(), ptcEnabled).stream()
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
