package app.maltese.yuki.execution.memory;

import app.maltese.yuki.domain.agent.ContextRepository;
import app.maltese.yuki.domain.memory.CoreMemoryRepository;
import app.maltese.yuki.domain.memory.MemoryGraphPort;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.tool.ToolRegistry;
import app.maltese.yuki.domain.tool.ToolSpec;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;

/**
 * Facade registering per-assistant L1 Core Memory, L2 Neo4j Temporal Knowledge Graph,
 * and PostgreSQL Progressive Context Recall tools into {@link ToolRegistry}.
 */
public final class MemoryTools {

    static final int HISTORY_MAX_ITEMS = ContextRecallTools.HISTORY_MAX_ITEMS;
    static final int HISTORY_MAX_CHARS = ContextRecallTools.HISTORY_MAX_CHARS;
    static final int TOOL_OUTPUT_PREVIEW_CHARS = ContextRecallTools.TOOL_OUTPUT_PREVIEW_CHARS;
    static final int ITEM_READ_DEFAULT_LIMIT = ContextRecallTools.ITEM_READ_DEFAULT_LIMIT;
    static final int ITEM_READ_MAX_LIMIT = ContextRecallTools.ITEM_READ_MAX_LIMIT;
    static final int GREP_SNIPPET_RADIUS = ContextRecallTools.GREP_SNIPPET_RADIUS;

    private MemoryTools() {
    }

    public static List<ToolSpec> allSpecs() {
        List<ToolSpec> specs = new ArrayList<>();
        specs.addAll(CoreMemoryTools.specs());
        specs.addAll(MemoryGraphTools.specs());
        specs.addAll(ContextRecallTools.specs());
        return List.copyOf(specs);
    }

    public static void registerAll(
            ToolRegistry registry,
            CoreMemoryRepository coreMemory,
            MemoryGraphPort memoryGraph,
            ContextRepository contextRepository,
            ObjectMapper mapper) {
        DomainPreconditions.requireNonNull(registry, "registry");
        ObjectMapper om = mapper == null ? new ObjectMapper() : mapper;
        CoreMemoryTools.register(registry, coreMemory, om);
        MemoryGraphTools.register(registry, memoryGraph, contextRepository, om);
        ContextRecallTools.register(registry, contextRepository, om);
    }
}
