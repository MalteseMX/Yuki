package app.maltese.yuki.execution.memory;

import app.maltese.yuki.domain.agent.ContextGrepRequest;
import app.maltese.yuki.domain.agent.ContextHistoryPage;
import app.maltese.yuki.domain.agent.ContextItem;
import app.maltese.yuki.domain.agent.ContextItemType;
import app.maltese.yuki.domain.agent.ContextRangeBounds;
import app.maltese.yuki.domain.agent.ContextRepository;
import app.maltese.yuki.domain.memory.CoreMemoryAuthor;
import app.maltese.yuki.domain.memory.CoreMemoryEntry;
import app.maltese.yuki.domain.memory.CoreMemoryRepository;
import app.maltese.yuki.domain.memory.CoreMemoryRevision;
import app.maltese.yuki.domain.memory.GraphEdge;
import app.maltese.yuki.domain.memory.GraphEntity;
import app.maltese.yuki.domain.memory.GraphEntityMergeSpec;
import app.maltese.yuki.domain.memory.GraphEpisode;
import app.maltese.yuki.domain.memory.GraphEpisodeRecordRequest;
import app.maltese.yuki.domain.memory.GraphFactUpsert;
import app.maltese.yuki.domain.memory.GraphInvalidateRequest;
import app.maltese.yuki.domain.memory.GraphInvalidateResult;
import app.maltese.yuki.domain.memory.GraphSearchRequest;
import app.maltese.yuki.domain.memory.GraphSearchResult;
import app.maltese.yuki.domain.memory.GraphTripleMatcher;
import app.maltese.yuki.domain.memory.GraphUpsertResult;
import app.maltese.yuki.domain.memory.MemoryGraphPort;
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

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Registers the per-assistant Memory V2 tools into {@link ToolRegistry}:
 * <ul>
 *   <li>L1 Core Memory (main assistant only): {@code core_memory_upsert}, {@code core_memory_delete}</li>
 *   <li>L2 Neo4j Temporal Graph: {@code memory_graph_search} (read), {@code memory_graph_upsert} (main only),
 *       {@code memory_graph_invalidate} (main only), {@code memory_record_episode} (main only)</li>
 *   <li>PG Progressive Context Recall (read): {@code context_history_fetch}, {@code context_item_read},
 *       {@code context_grep}</li>
 * </ul>
 */
public final class MemoryTools {

    static final int HISTORY_MAX_ITEMS = 20;
    static final int HISTORY_MAX_CHARS = 6_000;
    static final int TOOL_OUTPUT_PREVIEW_CHARS = 500;
    static final int ITEM_READ_DEFAULT_LIMIT = 4_000;
    static final int ITEM_READ_MAX_LIMIT = 16_000;
    static final int GREP_SNIPPET_RADIUS = 140;

    private MemoryTools() {
    }

    /**
     * Registers L1 Core Memory + Memory V2 Graph & Progressive Context Recall tools.
     */
    public static void registerAll(
            ToolRegistry registry,
            CoreMemoryRepository coreMemory,
            MemoryGraphPort memoryGraph,
            ContextRepository contextRepository,
            ObjectMapper mapper) {
        DomainPreconditions.requireNonNull(registry, "registry");
        ObjectMapper om = mapper == null ? new ObjectMapper() : mapper;
        if (coreMemory != null) {
            registry.register(new CoreMemoryUpsertTool(coreMemory, om));
            registry.register(new CoreMemoryDeleteTool(coreMemory, om));
        }
        MemoryGraphPort graphPort = memoryGraph == null ? MemoryGraphPort.noop() : memoryGraph;
        registry.register(new MemoryGraphSearchTool(graphPort, om));
        registry.register(new MemoryGraphUpsertTool(graphPort, contextRepository, om));
        registry.register(new MemoryGraphInvalidateTool(graphPort, om));
        registry.register(new MemoryRecordEpisodeTool(graphPort, contextRepository, om));

        if (contextRepository != null) {
            registry.register(new ContextHistoryFetchTool(contextRepository, om));
            registry.register(new ContextItemReadTool(contextRepository, om));
            registry.register(new ContextGrepTool(contextRepository, om));
        }
    }

    /**
     * @deprecated Retained temporarily until worker and api wiring switches to Memory V2.
     */
    @Deprecated(forRemoval = true)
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
        registry.register(new LegacyMemorySearchTool(searchPort, om));
        registry.register(new LegacyConversationDetailSearchTool(searchPort, om));
    }

    // -------------------------------------------------------------------------
    // L1 Core Memory Tools
    // -------------------------------------------------------------------------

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
            CoreMemoryEntry saved = repo.upsertEntry(
                    ctx.userId(), ctx.assistantId(),
                    text(args, "section"), text(args, "title"), text(args, "key"), text(args, "content"),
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

    // -------------------------------------------------------------------------
    // L2 Neo4j Dual-Layer Temporal Knowledge Graph Tools
    // -------------------------------------------------------------------------

    private static final class MemoryGraphSearchTool implements ToolHandler {
        private static final ToolSpec SPEC = new ToolSpec(
                "memory_graph_search",
                "Search the current assistant's long-term temporal knowledge graph (entities, bitemporal facts, "
                        + "and conversation timeline episodes). Returns edgeIds for updating/invalidating facts "
                        + "and PostgreSQL context anchors (epoch, itemRange, sourceItemId) for progressive recall.",
                new JsonObject("""
                        {
                          "type": "object",
                          "properties": {
                            "query": {"type": "string", "description": "Semantic or keyword query (optional when using entityNames or timeRange)."},
                            "entityNames": {"type": "array", "items": {"type": "string"}, "description": "Optional seed entity names or aliases to traverse from."},
                            "hops": {"type": "integer", "description": "Graph traversal depth (1-3, default 1)."},
                            "includeExpired": {"type": "boolean", "description": "Include invalidated/historical facts (default false)."},
                            "timeRange": {
                              "type": "object",
                              "properties": {
                                "from": {"type": "string", "description": "ISO-8601 start timestamp."},
                                "to": {"type": "string", "description": "ISO-8601 end timestamp."}
                              }
                            },
                            "limit": {"type": "integer", "description": "Max items per section (1-50, default 12)."}
                          }
                        }
                        """),
                ToolRisk.SAFE,
                ProgramAccess.READ);

        private final MemoryGraphPort graph;
        private final ObjectMapper mapper;

        MemoryGraphSearchTool(MemoryGraphPort graph, ObjectMapper mapper) {
            this.graph = graph;
            this.mapper = mapper;
        }

        @Override
        public ToolSpec spec() {
            return SPEC;
        }

        @Override
        public ToolResult execute(ToolExecContext ctx, String argumentsJson) {
            JsonNode args = mapper.readTree(argumentsJson == null || argumentsJson.isBlank() ? "{}" : argumentsJson);
            String query = text(args, "query");
            List<String> entityNames = stringArray(args.get("entityNames"));
            int hops = intOrDefault(args, "hops", 1);
            boolean includeExpired = args.has("includeExpired") && args.get("includeExpired").asBoolean(false);
            int limit = intOrDefault(args, "limit", 12);
            JsonNode tr = args.get("timeRange");
            Instant from = tr == null ? null : parseInstantOrNull(text(tr, "from"));
            Instant to = tr == null ? null : parseInstantOrNull(text(tr, "to"));

            GraphSearchResult result = graph.search(
                    ctx.userId(),
                    ctx.assistantId(),
                    new GraphSearchRequest(query, entityNames, hops, includeExpired, from, to, limit));

            Map<String, Object> out = new LinkedHashMap<>();
            out.put("enabled", graph.isEnabled());
            out.put("entities", result.entities().stream().map(MemoryTools::entityView).toList());
            out.put("edges", result.edges().stream().map(MemoryTools::edgeView).toList());
            out.put("episodes", result.episodes().stream().map(MemoryTools::episodeView).toList());
            return ToolResult.ok(mapper.writeValueAsString(out));
        }
    }

    private static final class MemoryGraphUpsertTool implements ToolHandler {
        private static final ToolSpec SPEC = new ToolSpec(
                "memory_graph_upsert",
                "Persist durable long-term entities and bitemporal facts to the knowledge graph. "
                        + "Use selectively: record lasting people, projects, preferences, decisions, identifiers, "
                        + "or state changes (pass supersedesEdgeIds when replacing outdated facts). "
                        + "Do not store chitchat or transient debugging steps. Include multilingual aliases "
                        + "(e.g. aliases: [\"Shanghai\", \"SH\"] for \"上海\") and exact IDs/URLs/repos/error codes in identifiers.",
                new JsonObject("""
                        {
                          "type": "object",
                          "properties": {
                            "facts": {
                              "type": "array",
                              "items": {
                                "type": "object",
                                "properties": {
                                  "subject": {"type": "string"},
                                  "subjectType": {"type": "string", "description": "person|project|organization|location|tool|concept|artifact"},
                                  "subjectAliases": {"type": "array", "items": {"type": "string"}},
                                  "subjectIdentifiers": {"type": "array", "items": {"type": "string"}},
                                  "subjectSummary": {"type": "string"},
                                  "predicate": {"type": "string", "description": "Concise relationship verb (e.g. leads, located_in, uses, prefers, decided)."},
                                  "object": {"type": "string"},
                                  "objectType": {"type": "string"},
                                  "objectAliases": {"type": "array", "items": {"type": "string"}},
                                  "objectIdentifiers": {"type": "array", "items": {"type": "string"}},
                                  "objectSummary": {"type": "string"},
                                  "fact": {"type": "string", "description": "Self-contained factual statement."},
                                  "validAt": {"type": "string", "description": "Optional ISO-8601 timestamp when the fact took effect."},
                                  "supersedesEdgeIds": {"type": "array", "items": {"type": "string"}, "description": "Optional existing edgeIds superseded by this fact."}
                                },
                                "required": ["subject", "predicate", "object", "fact"]
                              }
                            }
                          },
                          "required": ["facts"]
                        }
                        """),
                ToolRisk.SAFE,
                ProgramAccess.WRITE);

        private final MemoryGraphPort graph;
        private final ContextRepository contexts;
        private final ObjectMapper mapper;

        MemoryGraphUpsertTool(MemoryGraphPort graph, ContextRepository contexts, ObjectMapper mapper) {
            this.graph = graph;
            this.contexts = contexts;
            this.mapper = mapper;
        }

        @Override
        public ToolSpec spec() {
            return SPEC;
        }

        @Override
        public ToolResult execute(ToolExecContext ctx, String argumentsJson) {
            if (ctx.isSubAgent()) {
                return ToolResult.failed("memory_graph_upsert is forbidden for sub-agents (depth=" + ctx.depth() + ")");
            }
            JsonNode args = mapper.readTree(argumentsJson);
            JsonNode factsNode = args.get("facts");
            if (factsNode == null || !factsNode.isArray() || factsNode.isEmpty()) {
                return ToolResult.failed("facts must be a non-empty array");
            }
            List<GraphFactUpsert> upserts = new ArrayList<>(factsNode.size());
            for (JsonNode fn : factsNode) {
                List<UUID> supersedes = new ArrayList<>();
                for (String rawId : stringArray(fn.get("supersedesEdgeIds"))) {
                    supersedes.add(UUID.fromString(rawId));
                }
                upserts.add(new GraphFactUpsert(
                        text(fn, "subject"),
                        text(fn, "subjectType"),
                        stringArray(fn.get("subjectAliases")),
                        stringArray(fn.get("subjectIdentifiers")),
                        text(fn, "subjectSummary"),
                        text(fn, "predicate"),
                        text(fn, "object"),
                        text(fn, "objectType"),
                        stringArray(fn.get("objectAliases")),
                        stringArray(fn.get("objectIdentifiers")),
                        text(fn, "objectSummary"),
                        text(fn, "fact"),
                        parseInstantOrNull(text(fn, "validAt")),
                        supersedes));
            }
            Long latestItemId = contexts == null
                    ? null
                    : contexts.findLatestItemId(ctx.userId(), ctx.assistantId(), ctx.epoch()).orElse(null);

            GraphUpsertResult res = graph.upsertFacts(
                    ctx.userId(), ctx.assistantId(), upserts,
                    ctx.runId(), ctx.epoch(), latestItemId);

            Map<String, Object> out = new LinkedHashMap<>();
            out.put("enabled", graph.isEnabled());
            out.put("entities", res.entities().stream().map(MemoryTools::entityView).toList());
            out.put("edges", res.edges().stream().map(MemoryTools::edgeView).toList());
            out.put("invalidatedEdgeCount", res.invalidatedEdgeCount());
            return ToolResult.ok(mapper.writeValueAsString(out));
        }
    }

    private static final class MemoryGraphInvalidateTool implements ToolHandler {
        private static final ToolSpec SPEC = new ToolSpec(
                "memory_graph_invalidate",
                "Soft-invalidate obsolete facts in the knowledge graph (preserving bitemporal history) "
                        + "or merge duplicate entities.",
                new JsonObject("""
                        {
                          "type": "object",
                          "properties": {
                            "edgeIds": {"type": "array", "items": {"type": "string"}, "description": "Edge UUIDs to invalidate."},
                            "triples": {
                              "type": "array",
                              "items": {
                                "type": "object",
                                "properties": {
                                  "subject": {"type": "string"},
                                  "predicate": {"type": "string"},
                                  "object": {"type": "string"}
                                },
                                "required": ["subject", "predicate", "object"]
                              }
                            },
                            "mergeEntities": {
                              "type": "object",
                              "properties": {
                                "keep": {"type": "string", "description": "Canonical entity name to keep."},
                                "merge": {"type": "array", "items": {"type": "string"}, "description": "Duplicate entity names to fold into keep."}
                              },
                              "required": ["keep", "merge"]
                            },
                            "reason": {"type": "string", "description": "Brief reason for invalidation or merge."}
                          }
                        }
                        """),
                ToolRisk.SAFE,
                ProgramAccess.WRITE);

        private final MemoryGraphPort graph;
        private final ObjectMapper mapper;

        MemoryGraphInvalidateTool(MemoryGraphPort graph, ObjectMapper mapper) {
            this.graph = graph;
            this.mapper = mapper;
        }

        @Override
        public ToolSpec spec() {
            return SPEC;
        }

        @Override
        public ToolResult execute(ToolExecContext ctx, String argumentsJson) {
            if (ctx.isSubAgent()) {
                return ToolResult.failed("memory_graph_invalidate is forbidden for sub-agents (depth=" + ctx.depth() + ")");
            }
            JsonNode args = mapper.readTree(argumentsJson);
            List<UUID> edgeIds = new ArrayList<>();
            for (String idStr : stringArray(args.get("edgeIds"))) {
                edgeIds.add(UUID.fromString(idStr));
            }
            List<GraphTripleMatcher> triples = new ArrayList<>();
            JsonNode triplesNode = args.get("triples");
            if (triplesNode != null && triplesNode.isArray()) {
                for (JsonNode tn : triplesNode) {
                    triples.add(new GraphTripleMatcher(
                            text(tn, "subject"), text(tn, "predicate"), text(tn, "object")));
                }
            }
            GraphEntityMergeSpec mergeSpec = null;
            JsonNode mergeNode = args.get("mergeEntities");
            if (mergeNode != null && mergeNode.isObject()) {
                String keep = text(mergeNode, "keep");
                List<String> mergeList = stringArray(mergeNode.get("merge"));
                if (!keep.isBlank() && !mergeList.isEmpty()) {
                    mergeSpec = new GraphEntityMergeSpec(keep, mergeList);
                }
            }
            GraphInvalidateResult res = graph.invalidate(
                    ctx.userId(),
                    ctx.assistantId(),
                    new GraphInvalidateRequest(edgeIds, triples, mergeSpec, text(args, "reason")));
            return ToolResult.ok(mapper.writeValueAsString(Map.of(
                    "enabled", graph.isEnabled(),
                    "invalidatedEdgeCount", res.invalidatedEdgeCount(),
                    "mergedEntityCount", res.mergedEntityCount())));
        }
    }

    private static final class MemoryRecordEpisodeTool implements ToolHandler {
        private static final ToolSpec SPEC = new ToolSpec(
                "memory_record_episode",
                "Record a concise conversation milestone/topic episode in the timeline graph when a substantive "
                        + "discussion or task concludes (or before context compaction). Automatically binds current "
                        + "epoch and context item range for future recall.",
                new JsonObject("""
                        {
                          "type": "object",
                          "properties": {
                            "title": {"type": "string", "description": "Short topic title."},
                            "summary": {"type": "string", "description": "2-4 sentence summary of decisions and outcomes."},
                            "mentionedEntities": {"type": "array", "items": {"type": "string"}, "description": "Key entity names discussed in this episode."},
                            "startedAt": {"type": "string", "description": "Optional ISO-8601 start timestamp."},
                            "endedAt": {"type": "string", "description": "Optional ISO-8601 end timestamp."}
                          },
                          "required": ["title", "summary"]
                        }
                        """),
                ToolRisk.SAFE,
                ProgramAccess.WRITE);

        private final MemoryGraphPort graph;
        private final ContextRepository contexts;
        private final ObjectMapper mapper;

        MemoryRecordEpisodeTool(MemoryGraphPort graph, ContextRepository contexts, ObjectMapper mapper) {
            this.graph = graph;
            this.contexts = contexts;
            this.mapper = mapper;
        }

        @Override
        public ToolSpec spec() {
            return SPEC;
        }

        @Override
        public ToolResult execute(ToolExecContext ctx, String argumentsJson) {
            if (ctx.isSubAgent()) {
                return ToolResult.failed("memory_record_episode is forbidden for sub-agents (depth=" + ctx.depth() + ")");
            }
            JsonNode args = mapper.readTree(argumentsJson);
            Integer epoch = ctx.epoch();
            Long startItemId = null;
            Long endItemId = null;
            if (contexts != null) {
                Optional<ContextRangeBounds> bounds = contexts.findRunItemRange(
                        ctx.userId(), ctx.assistantId(), ctx.runId());
                if (bounds.isPresent()) {
                    epoch = bounds.get().epoch();
                    startItemId = bounds.get().startItemId();
                    endItemId = bounds.get().endItemId();
                } else {
                    Long latest = contexts.findLatestItemId(ctx.userId(), ctx.assistantId(), ctx.epoch()).orElse(null);
                    startItemId = latest;
                    endItemId = latest;
                }
            }
            GraphEpisode saved = graph.recordEpisode(
                    ctx.userId(),
                    ctx.assistantId(),
                    new GraphEpisodeRecordRequest(
                            text(args, "title"),
                            text(args, "summary"),
                            stringArray(args.get("mentionedEntities")),
                            parseInstantOrNull(text(args, "startedAt")),
                            parseInstantOrNull(text(args, "endedAt")),
                            epoch,
                            startItemId,
                            endItemId,
                            null,
                            null,
                            List.of(ctx.runId().toString())));
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("enabled", graph.isEnabled());
            out.put("episode", episodeView(saved));
            return ToolResult.ok(mapper.writeValueAsString(out));
        }
    }

    // -------------------------------------------------------------------------
    // PostgreSQL Progressive Context Recall & Zero-Tokenizer Grep Tools
    // -------------------------------------------------------------------------

    private static final class ContextHistoryFetchTool implements ToolHandler {
        private static final ToolSpec SPEC = new ToolSpec(
                "context_history_fetch",
                "Cursor-paginated recall of raw past conversation items and tool calls/outputs from PostgreSQL "
                        + "using anchors returned by memory_graph_search (epoch, startItemId, endItemId, runId). "
                        + "Excludes internal reasoning and system reminders. Long tool outputs are previewed with "
                        + "truncated=true; use context_item_read(itemId) to inspect them in full.",
                new JsonObject("""
                        {
                          "type": "object",
                          "properties": {
                            "epoch": {"type": "integer", "description": "Optional epoch number."},
                            "startItemId": {"type": "integer", "description": "Optional inclusive lower bound itemId."},
                            "endItemId": {"type": "integer", "description": "Optional inclusive upper bound itemId."},
                            "cursorId": {"type": "integer", "description": "Exclusive cursor itemId from previous page nextCursorId."},
                            "runId": {"type": "string", "description": "Optional run UUID filter."},
                            "limit": {"type": "integer", "description": "Max items to return (1-20, default 20)."}
                          }
                        }
                        """),
                ToolRisk.SAFE,
                ProgramAccess.READ);

        private final ContextRepository contexts;
        private final ObjectMapper mapper;

        ContextHistoryFetchTool(ContextRepository contexts, ObjectMapper mapper) {
            this.contexts = contexts;
            this.mapper = mapper;
        }

        @Override
        public ToolSpec spec() {
            return SPEC;
        }

        @Override
        public ToolResult execute(ToolExecContext ctx, String argumentsJson) {
            JsonNode args = mapper.readTree(argumentsJson == null || argumentsJson.isBlank() ? "{}" : argumentsJson);
            Integer epoch = nullableInt(args, "epoch");
            Long startItemId = nullableLong(args, "startItemId");
            Long endItemId = nullableLong(args, "endItemId");
            Long cursorId = nullableLong(args, "cursorId");
            String runIdStr = text(args, "runId");
            UUID runId = runIdStr.isBlank() ? null : UUID.fromString(runIdStr);
            int limit = Math.max(1, Math.min(HISTORY_MAX_ITEMS, intOrDefault(args, "limit", HISTORY_MAX_ITEMS)));

            ContextHistoryPage page = contexts.fetchHistory(
                    ctx.userId(), ctx.assistantId(), epoch, startItemId, endItemId, cursorId, runId, limit);

            // Correlate function_call call_id -> tool name within the page for richer previews.
            Map<String, String> toolNameByCallId = new HashMap<>();
            for (ContextItem item : page.items()) {
                if (item.itemType() == ContextItemType.FUNCTION_CALL) {
                    JsonNode p = readJsonQuietly(mapper, item.payloadJson());
                    String cid = text(p, "call_id");
                    String name = text(p, "name");
                    if (!cid.isBlank() && !name.isBlank()) {
                        toolNameByCallId.put(cid, name);
                    }
                }
            }

            List<Map<String, Object>> views = new ArrayList<>();
            int budgetRemaining = HISTORY_MAX_CHARS;
            boolean budgetCut = false;
            Long lastIncludedId = null;

            for (ContextItem item : page.items()) {
                JsonNode payload = readJsonQuietly(mapper, item.payloadJson());
                String rawContent = extractDisplayContent(item, payload);
                int totalChars = rawContent.length();
                boolean truncated = false;
                String displayContent = rawContent;

                if (item.itemType() == ContextItemType.FUNCTION_CALL_OUTPUT && totalChars > TOOL_OUTPUT_PREVIEW_CHARS) {
                    displayContent = rawContent.substring(0, TOOL_OUTPUT_PREVIEW_CHARS) + "...";
                    truncated = true;
                }
                if (displayContent.length() > budgetRemaining && !views.isEmpty()) {
                    budgetCut = true;
                    break;
                }
                if (displayContent.length() > budgetRemaining) {
                    displayContent = displayContent.substring(0, Math.max(100, budgetRemaining)) + "...";
                    truncated = true;
                }
                budgetRemaining -= displayContent.length();

                Map<String, Object> v = new LinkedHashMap<>();
                v.put("itemId", item.id());
                v.put("epoch", item.epoch());
                v.put("stepNo", item.stepNo());
                v.put("itemType", item.itemType().wireValue());
                if (item.runId() != null) {
                    v.put("runId", item.runId().toString());
                }
                if (item.itemType() == ContextItemType.FUNCTION_CALL) {
                    v.put("toolName", text(payload, "name"));
                    v.put("callId", text(payload, "call_id"));
                } else if (item.itemType() == ContextItemType.FUNCTION_CALL_OUTPUT) {
                    String cid = text(payload, "call_id");
                    v.put("callId", cid);
                    String resolvedTool = toolNameByCallId.get(cid);
                    if (resolvedTool != null) {
                        v.put("toolName", resolvedTool);
                    }
                }
                v.put("content", displayContent);
                v.put("totalChars", totalChars);
                if (truncated) {
                    v.put("truncated", true);
                }
                v.put("createdAt", item.createdAt().toString());
                views.add(v);
                lastIncludedId = item.id();
            }

            boolean hasMore = page.hasMore() || budgetCut;
            Long nextCursor = hasMore ? lastIncludedId : null;

            Map<String, Object> out = new LinkedHashMap<>();
            out.put("items", views);
            out.put("hasMore", hasMore);
            if (nextCursor != null) {
                out.put("nextCursorId", nextCursor);
            }
            return ToolResult.ok(mapper.writeValueAsString(out));
        }
    }

    private static final class ContextItemReadTool implements ToolHandler {
        private static final ToolSpec SPEC = new ToolSpec(
                "context_item_read",
                "Read a specific context item (such as a large FUNCTION_CALL_OUTPUT) by itemId in O(1) chunks "
                        + "using offset/limit or jumping to a keyword.",
                new JsonObject("""
                        {
                          "type": "object",
                          "properties": {
                            "itemId": {"type": "integer", "description": "Primary key of the context item to read."},
                            "offset": {"type": "integer", "description": "0-based character offset (default 0)."},
                            "limit": {"type": "integer", "description": "Characters to return (1-16000, default 4000)."},
                            "keyword": {"type": "string", "description": "Optional substring to jump directly to inside the item."}
                          },
                          "required": ["itemId"]
                        }
                        """),
                ToolRisk.SAFE,
                ProgramAccess.READ);

        private final ContextRepository contexts;
        private final ObjectMapper mapper;

        ContextItemReadTool(ContextRepository contexts, ObjectMapper mapper) {
            this.contexts = contexts;
            this.mapper = mapper;
        }

        @Override
        public ToolSpec spec() {
            return SPEC;
        }

        @Override
        public ToolResult execute(ToolExecContext ctx, String argumentsJson) {
            JsonNode args = mapper.readTree(argumentsJson);
            Long itemId = nullableLong(args, "itemId");
            if (itemId == null || itemId <= 0) {
                return ToolResult.failed("itemId must be a positive integer");
            }
            Optional<ContextItem> itemOpt = contexts.findById(ctx.userId(), ctx.assistantId(), itemId);
            if (itemOpt.isEmpty()) {
                return ToolResult.failed("Context item not found: " + itemId);
            }
            ContextItem item = itemOpt.get();
            JsonNode payload = readJsonQuietly(mapper, item.payloadJson());
            String full = extractDisplayContent(item, payload);
            int totalChars = full.length();

            int limit = Math.max(1, Math.min(ITEM_READ_MAX_LIMIT, intOrDefault(args, "limit", ITEM_READ_DEFAULT_LIMIT)));
            int offset = Math.max(0, intOrDefault(args, "offset", 0));
            String keyword = text(args, "keyword");
            if (!keyword.isBlank()) {
                int idx = full.toLowerCase(Locale.ROOT).indexOf(keyword.toLowerCase(Locale.ROOT), offset);
                if (idx >= 0) {
                    int leadIn = Math.min(200, Math.max(0, (limit - keyword.length()) / 3));
                    offset = Math.max(0, idx - leadIn);
                }
            }
            int safeStart = Math.min(offset, totalChars);
            int safeEnd = Math.min(totalChars, safeStart + limit);
            String slice = full.substring(safeStart, safeEnd);

            Map<String, Object> out = new LinkedHashMap<>();
            out.put("itemId", item.id());
            out.put("epoch", item.epoch());
            out.put("stepNo", item.stepNo());
            out.put("itemType", item.itemType().wireValue());
            out.put("offset", safeStart);
            out.put("limit", limit);
            out.put("totalChars", totalChars);
            out.put("hasMore", safeEnd < totalChars);
            out.put("content", slice);
            out.put("createdAt", item.createdAt().toString());
            return ToolResult.ok(mapper.writeValueAsString(out));
        }
    }

    private static final class ContextGrepTool implements ToolHandler {
        private static final ToolSpec SPEC = new ToolSpec(
                "context_grep",
                "Zero-tokenizer multi-pattern OR substring or regex search across past conversation messages, "
                        + "tool calls, and tool outputs (excluding internal reasoning and system reminders). "
                        + "Tool outputs and logs often appear in English, Pinyin, abbreviations, or code identifiers: "
                        + "pass Chinese/English/Pinyin/alias variants together in patterns (e.g. [\"上海\", \"shanghai\", \"cn-east\"]).",
                new JsonObject("""
                        {
                          "type": "object",
                          "properties": {
                            "patterns": {
                              "type": "array",
                              "items": {"type": "string"},
                              "description": "One or more literal substrings or regexes combined with OR."
                            },
                            "regex": {"type": "boolean", "description": "Treat patterns as case-insensitive PostgreSQL regexes (default false)."},
                            "toolName": {"type": "string", "description": "Optional tool name filter (matches both function_call and its function_call_output)."},
                            "epoch": {"type": "integer", "description": "Optional epoch filter."},
                            "startItemId": {"type": "integer", "description": "Optional lower bound itemId."},
                            "endItemId": {"type": "integer", "description": "Optional upper bound itemId."},
                            "limit": {"type": "integer", "description": "Maximum matches (1-50, default 15)."}
                          },
                          "required": ["patterns"]
                        }
                        """),
                ToolRisk.SAFE,
                ProgramAccess.READ);

        private final ContextRepository contexts;
        private final ObjectMapper mapper;

        ContextGrepTool(ContextRepository contexts, ObjectMapper mapper) {
            this.contexts = contexts;
            this.mapper = mapper;
        }

        @Override
        public ToolSpec spec() {
            return SPEC;
        }

        @Override
        public ToolResult execute(ToolExecContext ctx, String argumentsJson) {
            JsonNode args = mapper.readTree(argumentsJson);
            List<String> patterns = stringArray(args.get("patterns"));
            if (patterns.isEmpty()) {
                return ToolResult.failed("patterns must be a non-empty array of strings");
            }
            boolean regex = args.has("regex") && args.get("regex").asBoolean(false);
            String toolName = text(args, "toolName");
            Integer epoch = nullableInt(args, "epoch");
            Long startItemId = nullableLong(args, "startItemId");
            Long endItemId = nullableLong(args, "endItemId");
            int limit = intOrDefault(args, "limit", 15);

            List<ContextItem> hits;
            try {
                hits = contexts.grepItems(
                        ctx.userId(),
                        ctx.assistantId(),
                        new ContextGrepRequest(patterns, regex, toolName, epoch, startItemId, endItemId, limit));
            } catch (IllegalArgumentException badRegex) {
                return ToolResult.failed(badRegex.getMessage());
            }

            List<Map<String, Object>> matches = new ArrayList<>(hits.size());
            for (ContextItem item : hits) {
                String text = item.searchText();
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("itemId", item.id());
                m.put("epoch", item.epoch());
                m.put("stepNo", item.stepNo());
                m.put("itemType", item.itemType().wireValue());
                if (item.runId() != null) {
                    m.put("runId", item.runId().toString());
                }
                m.put("totalChars", text.length());
                m.put("snippet", buildSnippet(text, patterns));
                m.put("createdAt", item.createdAt().toString());
                matches.add(m);
            }
            return ToolResult.ok(mapper.writeValueAsString(Map.of("matches", matches)));
        }
    }

    // -------------------------------------------------------------------------
    // Legacy shims (removed in worker/api wiring commit)
    // -------------------------------------------------------------------------

    private static final class LegacyMemorySearchTool implements ToolHandler {
        private static final ToolSpec SPEC = new ToolSpec(
                "memory_search",
                "Search the current assistant's long-term episodic memories and historical epoch summaries.",
                new JsonObject("""
                        {
                          "type": "object",
                          "properties": {
                            "query": {"type": "string"},
                            "topK": {"type": "integer"}
                          },
                          "required": ["query"]
                        }
                        """),
                ToolRisk.SAFE,
                ProgramAccess.READ);

        private final MemorySearchPort search;
        private final ObjectMapper mapper;

        LegacyMemorySearchTool(MemorySearchPort search, ObjectMapper mapper) {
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
            int topK = intOrDefault(args, "topK", 8);
            List<MemorySearchHit> hits = search.searchMemories(ctx.userId(), ctx.assistantId(), text(args, "query"), topK);
            return ToolResult.ok(mapper.writeValueAsString(Map.of("hits", hits)));
        }
    }

    private static final class LegacyConversationDetailSearchTool implements ToolHandler {
        private static final ToolSpec SPEC = new ToolSpec(
                "conversation_detail_search",
                "Search exact verbatim details from the current assistant's past conversation context items.",
                new JsonObject("""
                        {
                          "type": "object",
                          "properties": {
                            "query": {"type": "string"},
                            "topK": {"type": "integer"}
                          },
                          "required": ["query"]
                        }
                        """),
                ToolRisk.SAFE,
                ProgramAccess.READ);

        private final MemorySearchPort search;
        private final ObjectMapper mapper;

        LegacyConversationDetailSearchTool(MemorySearchPort search, ObjectMapper mapper) {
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
            int topK = intOrDefault(args, "topK", 8);
            List<MemorySearchHit> hits = search.searchConversationDetails(ctx.userId(), ctx.assistantId(), text(args, "query"), topK);
            return ToolResult.ok(mapper.writeValueAsString(Map.of("hits", hits)));
        }
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private static Map<String, Object> entityView(GraphEntity e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("entityId", e.id().toString());
        m.put("name", e.name());
        m.put("entityType", e.entityType());
        if (!e.aliases().isEmpty()) {
            m.put("aliases", e.aliases());
        }
        if (!e.identifiers().isEmpty()) {
            m.put("identifiers", e.identifiers());
        }
        if (!e.summary().isBlank()) {
            m.put("summary", e.summary());
        }
        m.put("updatedAt", e.updatedAt().toString());
        return m;
    }

    private static Map<String, Object> edgeView(GraphEdge e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("edgeId", e.id().toString());
        m.put("subject", e.sourceEntityName());
        m.put("predicate", e.predicate());
        m.put("object", e.targetEntityName());
        m.put("fact", e.fact());
        m.put("active", e.isActive());
        m.put("validAt", e.validAt().toString());
        if (e.invalidAt() != null) {
            m.put("invalidAt", e.invalidAt().toString());
        }
        if (!e.invalidationReason().isBlank()) {
            m.put("invalidationReason", e.invalidationReason());
        }
        if (e.sourceRunId() != null || e.sourceEpoch() != null || e.sourceItemId() != null) {
            Map<String, Object> anchor = new LinkedHashMap<>();
            if (e.sourceRunId() != null) {
                anchor.put("runId", e.sourceRunId().toString());
            }
            if (e.sourceEpoch() != null) {
                anchor.put("epoch", e.sourceEpoch());
            }
            if (e.sourceItemId() != null) {
                anchor.put("sourceItemId", e.sourceItemId());
            }
            m.put("anchor", anchor);
        }
        return m;
    }

    private static Map<String, Object> episodeView(GraphEpisode ep) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("episodeId", ep.id().toString());
        m.put("title", ep.title());
        m.put("summary", ep.summary());
        m.put("startedAt", ep.startedAt().toString());
        m.put("endedAt", ep.endedAt().toString());
        if (ep.epoch() != null) {
            m.put("epoch", ep.epoch());
        }
        if (ep.startItemId() != null || ep.endItemId() != null) {
            Map<String, Object> range = new LinkedHashMap<>();
            if (ep.startItemId() != null) {
                range.put("startItemId", ep.startItemId());
            }
            if (ep.endItemId() != null) {
                range.put("endItemId", ep.endItemId());
            }
            m.put("itemRange", range);
        }
        if (!ep.runIds().isEmpty()) {
            m.put("runIds", ep.runIds());
        }
        if (!ep.mentionedEntities().isEmpty()) {
            m.put("mentionedEntities", ep.mentionedEntities());
        }
        return m;
    }

    private static String extractDisplayContent(ContextItem item, JsonNode payload) {
        if (payload != null) {
            switch (item.itemType()) {
                case FUNCTION_CALL_OUTPUT -> {
                    JsonNode out = payload.get("output");
                    if (out != null && !out.isNull()) {
                        return out.asString();
                    }
                }
                case FUNCTION_CALL -> {
                    String name = text(payload, "name");
                    String arguments = text(payload, "arguments");
                    if (!name.isBlank() || !arguments.isBlank()) {
                        return name + "(" + arguments + ")";
                    }
                }
                case USER_MESSAGE, ASSISTANT_MESSAGE -> {
                    JsonNode content = payload.get("content");
                    if (content != null && content.isArray()) {
                        StringBuilder sb = new StringBuilder();
                        for (JsonNode part : content) {
                            JsonNode t = part.get("text");
                            if (t != null && !t.isNull() && !t.asString().isBlank()) {
                                if (!sb.isEmpty()) {
                                    sb.append('\n');
                                }
                                sb.append(t.asString());
                            }
                        }
                        if (!sb.isEmpty()) {
                            return sb.toString();
                        }
                    }
                }
                default -> {
                }
            }
        }
        return item.searchText().isBlank() ? item.payloadJson() : item.searchText();
    }

    private static String buildSnippet(String text, List<String> patterns) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        String lower = text.toLowerCase(Locale.ROOT);
        int matchIdx = -1;
        for (String p : patterns) {
            int idx = lower.indexOf(p.toLowerCase(Locale.ROOT));
            if (idx >= 0 && (matchIdx < 0 || idx < matchIdx)) {
                matchIdx = idx;
            }
        }
        if (matchIdx < 0) {
            return text.length() <= GREP_SNIPPET_RADIUS * 2
                    ? text
                    : text.substring(0, GREP_SNIPPET_RADIUS * 2) + "...";
        }
        int start = Math.max(0, matchIdx - GREP_SNIPPET_RADIUS);
        int end = Math.min(text.length(), matchIdx + GREP_SNIPPET_RADIUS);
        String prefix = start > 0 ? "..." : "";
        String suffix = end < text.length() ? "..." : "";
        return prefix + text.substring(start, end) + suffix;
    }

    private static JsonNode readJsonQuietly(ObjectMapper mapper, String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return mapper.readTree(raw);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode c = node == null ? null : node.get(field);
        return (c == null || c.isNull()) ? "" : c.asString().trim();
    }

    private static int intOrDefault(JsonNode node, String field, int fallback) {
        JsonNode c = node == null ? null : node.get(field);
        return (c != null && c.isNumber()) ? c.asInt() : fallback;
    }

    private static Integer nullableInt(JsonNode node, String field) {
        JsonNode c = node == null ? null : node.get(field);
        return (c != null && c.isNumber()) ? c.asInt() : null;
    }

    private static Long nullableLong(JsonNode node, String field) {
        JsonNode c = node == null ? null : node.get(field);
        return (c != null && c.isNumber()) ? c.asLong() : null;
    }

    private static List<String> stringArray(JsonNode node) {
        if (node == null || !node.isArray()) {
            return List.of();
        }
        List<String> out = new ArrayList<>(node.size());
        for (JsonNode n : node) {
            if (n != null && !n.isNull()) {
                String v = n.asString().trim();
                if (!v.isBlank()) {
                    out.add(v);
                }
            }
        }
        return List.copyOf(out);
    }

    private static Instant parseInstantOrNull(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Instant.parse(raw.trim());
        } catch (RuntimeException ex) {
            return null;
        }
    }
}
