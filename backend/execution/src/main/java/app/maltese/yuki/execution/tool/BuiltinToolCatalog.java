package app.maltese.yuki.execution.tool;

import app.maltese.yuki.domain.tool.ToolSpec;
import app.maltese.yuki.execution.browser.BrowserTools;
import app.maltese.yuki.execution.memory.MemoryTools;
import app.maltese.yuki.execution.ptc.RunCodeTool;
import app.maltese.yuki.execution.search.TavilySearchTool;
import app.maltese.yuki.execution.subagent.SpawnSubagentTool;
import app.maltese.yuki.execution.workspace.WorkspaceTools;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Pure metadata catalog of built-in tools for read-only inspection (e.g. API {@code /api/v1/tools})
 * without instantiating runtime tool handlers or storage/sandbox dependencies.
 */
public final class BuiltinToolCatalog {

    private BuiltinToolCatalog() {
    }

    public static List<ToolSpec> listSpecs(boolean browserEnabled, boolean ptcEnabled) {
        List<ToolSpec> specs = new ArrayList<>();
        specs.add(SendMessageTool.SPEC);
        specs.addAll(WorkspaceTools.allSpecs());
        specs.addAll(MemoryTools.allSpecs());
        specs.add(SpawnSubagentTool.SPEC);
        specs.add(TavilySearchTool.SPEC);
        if (browserEnabled) {
            specs.addAll(BrowserTools.allSpecs());
        }
        if (ptcEnabled) {
            specs.add(RunCodeTool.SPEC);
        }
        specs.sort(Comparator.comparing(ToolSpec::name));
        return List.copyOf(specs);
    }
}
