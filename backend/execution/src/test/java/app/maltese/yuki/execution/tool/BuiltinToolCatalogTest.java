package app.maltese.yuki.execution.tool;

import app.maltese.yuki.domain.tool.ToolSpec;
import app.maltese.yuki.execution.ptc.RunCodeTool;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BuiltinToolCatalogTest {

    @Test
    void listsBaseToolsAndTogglesOptionalFeatureTools() {
        List<ToolSpec> base = BuiltinToolCatalog.listSpecs(false, false);
        Set<String> baseNames = base.stream().map(ToolSpec::name).collect(Collectors.toSet());
        assertEquals(base.size(), baseNames.size(), "tool names must be unique");
        assertTrue(baseNames.contains("send_message"));
        assertTrue(baseNames.contains("workspace_read"));
        assertTrue(baseNames.contains("memory_graph_search"));
        assertTrue(baseNames.contains("context_grep"));
        assertTrue(baseNames.contains("spawn_subagent"));
        assertTrue(baseNames.contains("web_search"));
        assertFalse(baseNames.contains("browser_open"));
        assertFalse(baseNames.contains(RunCodeTool.TOOL_NAME));

        List<ToolSpec> withAll = BuiltinToolCatalog.listSpecs(true, true);
        Set<String> allNames = withAll.stream().map(ToolSpec::name).collect(Collectors.toSet());
        assertTrue(allNames.contains("browser_open"));
        assertTrue(allNames.contains("browser_request_takeover"));
        assertTrue(allNames.contains("sandbox_shell"));
        assertTrue(allNames.contains(RunCodeTool.TOOL_NAME));
        assertEquals(base.size() + 9, withAll.size());
    }
}
