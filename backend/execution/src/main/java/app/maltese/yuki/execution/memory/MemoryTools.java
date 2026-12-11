package app.maltese.yuki.execution.memory;

import app.maltese.yuki.domain.memory.CoreMemoryAuthor;
import app.maltese.yuki.domain.memory.CoreMemoryEntry;
import app.maltese.yuki.domain.memory.CoreMemoryRepository;
import app.maltese.yuki.domain.memory.CoreMemoryRevision;
import app.maltese.yuki.domain.memory.MemorySearchHit;
import app.maltese.yuki.domain.memory.MemorySearchPort;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.JsonObject;
import app.maltese.yuki.domain.tool.ProgramAccess;
import app.maltese.yuki.domain.tool.ToolExecContext;
import app.maltese.yuki.domain.tool.ToolHandler;
import app.maltese.yuki.domain.tool.ToolRegistry;
import app.maltese.yuki.domain.tool.ToolResult;
import app.maltese.yuki.domain.tool.ToolRisk;
import app.maltese.yuki.domain.tool.ToolSpec;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Registers the 4 per-assistant memory tools into {@link ToolRegistry}:
 * {@code core_memory_upsert}, {@code core_memory_delete} (both forbidden for sub-agents),
 * {@code memory_search}, and {@code conversation_detail_search}.
 */
public final class MemoryTools {

    private MemoryTools() {
    }

    public static void registerAll(
            ToolRegistry registry,
            CoreMemoryRepository coreMemory,
            MemorySearchPort memorySearch,
            ObjectMapper mapper) {
        DomainPreconditions.requireNonNull(registry, "registry");
        ObjectMapper om = mapper == null ? new ObjectMapper() : mapper;
        if (coreMemory != null) {
            registry.register(new CoreMemoryUpsertTool(coreMemory, om));
            registry.register(new CoreMemoryDeleteTool(coreMemory, om));
        }
        MemorySearchPort searchPort = memorySearch == null ? MemorySearchPort.empty() : memorySearch;
        registry.register(new MemorySearchTool(searchPort, om));
        registry.register(new ConversationDetailSearchTool(searchPort, om));
    }

    private static final class CoreMemoryUpsertTool implements ToolHandler {
        private static final ToolSpec SPEC = new ToolSpec(
                "core_memory_upsert",
                "Create or update a persistent L1 Core Memory entry for the current assistant.",
                new JsonObject("""
                        {
                          "type": "object",
                          "properties": {
                            "section": {"type": "string", "description": "Section slug (e.g. user_profile, preferences, projects)."},
                            "title": {"type": "string", "description": "Optional human-readable section title."},
                            "key": {"type": "string", "description": "Unique entry key within the section."},
                            "content": {"type": "string", "description": "Concise factual value to remember."}
                          },
                          "required": ["section", "key", "content"]
                        }
                        """),
                ToolRisk.SAFE,
                ProgramAccess.WRITE);

        private final CoreMemoryRepository repo;
        private final ObjectMapper mapper;

        CoreMemoryUpsertTool(CoreMemoryRepository repo, ObjectMapper mapper) {
            this.repo = repo;
            this.mapper = mapper;
        }

        @Override
        public ToolSpec spec() {
            return SPEC;
        }

        @Override
        public ToolResult execute(ToolExecContext ctx, String argumentsJson) {
            if (ctx.isSubAgent()) {
                return ToolResult.failed("core_memory_upsert is forbidden for sub-agents (depth=" + ctx.depth() + ")");
            }
            JsonNode args = mapper.readTree(argumentsJson);
            String section = text(args, "section");
            String title = text(args, "title");
            String key = text(args, "key");
            String content = text(args, "content");
            CoreMemoryEntry saved = repo.upsertEntry(
                    ctx.userId(), ctx.assistantId(), section, title, key, content,
                    CoreMemoryAuthor.MAIN_AGENT, ctx.runId(), ctx.stepNo());
            return ToolResult.ok(mapper.writeValueAsString(Map.of(
                    "entryId", saved.id().toString(),
                    "rev", saved.rev(),
                    "key", saved.entryKey())));
        }
    }

    private static final class CoreMemoryDeleteTool implements ToolHandler {
        private static final ToolSpec SPEC = new ToolSpec(
                "core_memory_delete",
                "Delete an obsolete L1 Core Memory entry by section and key.",
                new JsonObject("""
                        {
                          "type": "object",
                          "properties": {
                            "section": {"type": "string", "description": "Section slug."},
                            "key": {"type": "string", "description": "Entry key to delete."}
                          },
                          "required": ["section", "key"]
                        }
                        """),
                ToolRisk.SAFE,
                ProgramAccess.WRITE);

        private final CoreMemoryRepository repo;
        private final ObjectMapper mapper;

        CoreMemoryDeleteTool(CoreMemoryRepository repo, ObjectMapper mapper) {
            this.repo = repo;
            this.mapper = mapper;
        }

        @Override
        public ToolSpec spec() {
            return SPEC;
        }

        @Override
        public ToolResult execute(ToolExecContext ctx, String argumentsJson) {
            if (ctx.isSubAgent()) {
                return ToolResult.failed("core_memory_delete is forbidden for sub-agents (depth=" + ctx.depth() + ")");
            }
            JsonNode args = mapper.readTree(argumentsJson);
            Optional<CoreMemoryRevision> deleted = repo.deleteEntryByKey(
                    ctx.userId(), ctx.assistantId(), text(args, "section"), text(args, "key"),
                    CoreMemoryAuthor.MAIN_AGENT, ctx.runId(), ctx.stepNo());
            return ToolResult.ok(mapper.writeValueAsString(Map.of(
                    "deleted", deleted.isPresent(),
                    "rev", deleted.map(CoreMemoryRevision::rev).orElse(0L))));
        }
    }

    private static final class MemorySearchTool implements ToolHandler {
        private static final ToolSpec SPEC = new ToolSpec(
                "memory_search",
                "Search the current assistant's long-term episodic memories and historical epoch summaries.",
                new JsonObject("""
                        {
                          "type": "object",
                          "properties": {
                            "query": {"type": "string", "description": "Natural language search query."},
                            "topK": {"type": "integer", "description": "Maximum number of results (1-20, default 8)."}
                          },
                          "required": ["query"]
                        }
                        """),
                ToolRisk.SAFE,
                ProgramAccess.READ);

        private final MemorySearchPort search;
        private final ObjectMapper mapper;

        MemorySearchTool(MemorySearchPort search, ObjectMapper mapper) {
            this.search = search;
            this.mapper = mapper;
        }

        @Override
        public ToolSpec spec() {
            return SPEC;
        }

        @Override
        public ToolResult execute(ToolExecContext ctx, String argumentsJson) {
            JsonNode args = mapper.readTree(argumentsJson);
            String query = text(args, "query");
            int topK = args.has("topK") && args.get("topK").isNumber() ? args.get("topK").asInt() : 8;
            List<MemorySearchHit> hits = search.searchMemories(ctx.userId(), ctx.assistantId(), query, topK);
            return ToolResult.ok(mapper.writeValueAsString(Map.of("hits", toHitViews(hits))));
        }
    }

    private static final class ConversationDetailSearchTool implements ToolHandler {
        private static final ToolSpec SPEC = new ToolSpec(
                "conversation_detail_search",
                "Search exact verbatim details from the current assistant's past conversation context items.",
                new JsonObject("""
                        {
                          "type": "object",
                          "properties": {
                            "query": {"type": "string", "description": "Keyword or phrase to locate in past turns."},
                            "topK": {"type": "integer", "description": "Maximum number of results (1-20, default 8)."}
                          },
                          "required": ["query"]
                        }
                        """),
                ToolRisk.SAFE,
                ProgramAccess.READ);

        private final MemorySearchPort search;
        private final ObjectMapper mapper;

        ConversationDetailSearchTool(MemorySearchPort search, ObjectMapper mapper) {
            this.search = search;
            this.mapper = mapper;
        }

        @Override
        public ToolSpec spec() {
            return SPEC;
        }

        @Override
        public ToolResult execute(ToolExecContext ctx, String argumentsJson) {
            JsonNode args = mapper.readTree(argumentsJson);
            String query = text(args, "query");
            int topK = args.has("topK") && args.get("topK").isNumber() ? args.get("topK").asInt() : 8;
            List<MemorySearchHit> hits = search.searchConversationDetails(ctx.userId(), ctx.assistantId(), query, topK);
            return ToolResult.ok(mapper.writeValueAsString(Map.of("hits", toHitViews(hits))));
        }
    }

    private static List<Map<String, Object>> toHitViews(List<MemorySearchHit> hits) {
        return hits.stream().map(h -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("source", h.source());
            m.put("id", h.id());
            m.put("score", h.score());
            m.put("title", h.title());
            m.put("content", h.content());
            if (!h.tags().isEmpty()) {
                m.put("tags", h.tags());
            }
            if (h.epoch() != null) {
                m.put("epoch", h.epoch());
            }
            if (h.createdAt() != null) {
                m.put("createdAt", h.createdAt().toString());
            }
            return m;
        }).toList();
    }

    private static String text(JsonNode node, String field) {
        JsonNode c = node == null ? null : node.get(field);
        return (c == null || c.isNull()) ? "" : c.asString().trim();
    }
}
