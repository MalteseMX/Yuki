package app.maltese.yuki.execution.memory;

import app.maltese.yuki.domain.agent.ContextRangeBounds;
import app.maltese.yuki.domain.agent.ContextRepository;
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
import app.maltese.yuki.domain.shared.RawJson;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static app.maltese.yuki.execution.memory.MemoryToolJson.intOrDefault;
import static app.maltese.yuki.execution.memory.MemoryToolJson.parseInstantOrNull;
import static app.maltese.yuki.execution.memory.MemoryToolJson.stringArray;
import static app.maltese.yuki.execution.memory.MemoryToolJson.text;

/**
 * L2 Neo4j temporal knowledge graph tools: {@code memory_graph_search}, {@code memory_graph_upsert},
 * {@code memory_graph_invalidate}, and {@code memory_record_episode}.
 */
final class MemoryGraphTools {

    private MemoryGraphTools() {
    }

    static List<ToolSpec> specs() {
        return List.of(SearchTool.SPEC, UpsertTool.SPEC, InvalidateTool.SPEC, RecordEpisodeTool.SPEC);
    }

    static void register(
            ToolRegistry registry,
            MemoryGraphPort memoryGraph,
            ContextRepository contextRepository,
            ObjectMapper mapper) {
        MemoryGraphPort graphPort = memoryGraph == null ? MemoryGraphPort.noop() : memoryGraph;
        registry.register(new SearchTool(graphPort, mapper));
        registry.register(new UpsertTool(graphPort, contextRepository, mapper));
        registry.register(new InvalidateTool(graphPort, mapper));
        registry.register(new RecordEpisodeTool(graphPort, contextRepository, mapper));
    }

    private static final class SearchTool implements ToolHandler {
        private static final ToolSpec SPEC = new ToolSpec(
                "memory_graph_search",
                "Search the current assistant's long-term temporal knowledge graph (entities, bitemporal facts, "
                        + "and conversation timeline episodes). Returns edgeIds for updating/invalidating facts "
                        + "and PostgreSQL context anchors (epoch, itemRange, sourceItemId) for progressive recall.",
                new RawJson("""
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

        SearchTool(MemoryGraphPort graph, ObjectMapper mapper) {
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
            JsonNode timeRange = args.get("timeRange");
            Instant from = timeRange == null ? null : parseInstantOrNull(text(timeRange, "from"));
            Instant to = timeRange == null ? null : parseInstantOrNull(text(timeRange, "to"));

            GraphSearchResult result = graph.search(
                    ctx.userId(),
                    ctx.assistantId(),
                    new GraphSearchRequest(query, entityNames, hops, includeExpired, from, to, limit));

            Map<String, Object> out = new LinkedHashMap<>();
            out.put("enabled", graph.isEnabled());
            out.put("entities", result.entities().stream().map(MemoryGraphTools::entityView).toList());
            out.put("edges", result.edges().stream().map(MemoryGraphTools::edgeView).toList());
            out.put("episodes", result.episodes().stream().map(MemoryGraphTools::episodeView).toList());
            return ToolResult.ok(mapper.writeValueAsString(out));
        }
    }

    private static final class UpsertTool implements ToolHandler {
        private static final ToolSpec SPEC = new ToolSpec(
                "memory_graph_upsert",
                "Persist durable long-term entities and bitemporal facts to the knowledge graph. "
                        + "Use selectively: record lasting people, projects, preferences, decisions, identifiers, "
                        + "or state changes (pass supersedesEdgeIds when replacing outdated facts). "
                        + "Do not store chitchat or transient debugging steps. Include multilingual aliases "
                        + "(e.g. aliases: [\"Shanghai\", \"SH\"] for \"上海\") and exact IDs/URLs/repos/error codes in identifiers.",
                new RawJson("""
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

        UpsertTool(MemoryGraphPort graph, ContextRepository contexts, ObjectMapper mapper) {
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
            for (JsonNode factNode : factsNode) {
                List<UUID> supersedes = new ArrayList<>();
                for (String rawId : stringArray(factNode.get("supersedesEdgeIds"))) {
                    supersedes.add(UUID.fromString(rawId));
                }
                upserts.add(new GraphFactUpsert(
                        text(factNode, "subject"),
                        text(factNode, "subjectType"),
                        stringArray(factNode.get("subjectAliases")),
                        stringArray(factNode.get("subjectIdentifiers")),
                        text(factNode, "subjectSummary"),
                        text(factNode, "predicate"),
                        text(factNode, "object"),
                        text(factNode, "objectType"),
                        stringArray(factNode.get("objectAliases")),
                        stringArray(factNode.get("objectIdentifiers")),
                        text(factNode, "objectSummary"),
                        text(factNode, "fact"),
                        parseInstantOrNull(text(factNode, "validAt")),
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
            out.put("entities", res.entities().stream().map(MemoryGraphTools::entityView).toList());
            out.put("edges", res.edges().stream().map(MemoryGraphTools::edgeView).toList());
            out.put("invalidatedEdgeCount", res.invalidatedEdgeCount());
            return ToolResult.ok(mapper.writeValueAsString(out));
        }
    }

    private static final class InvalidateTool implements ToolHandler {
        private static final ToolSpec SPEC = new ToolSpec(
                "memory_graph_invalidate",
                "Soft-invalidate obsolete facts in the knowledge graph (preserving bitemporal history) "
                        + "or merge duplicate entities.",
                new RawJson("""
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

        InvalidateTool(MemoryGraphPort graph, ObjectMapper mapper) {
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
                for (JsonNode tripleNode : triplesNode) {
                    triples.add(new GraphTripleMatcher(
                            text(tripleNode, "subject"),
                            text(tripleNode, "predicate"),
                            text(tripleNode, "object")));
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

    private static final class RecordEpisodeTool implements ToolHandler {
        private static final ToolSpec SPEC = new ToolSpec(
                "memory_record_episode",
                "Record a concise conversation milestone/topic episode in the timeline graph when a substantive "
                        + "discussion or task concludes (or before context compaction). Automatically binds current "
                        + "epoch and context item range for future recall.",
                new RawJson("""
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

        RecordEpisodeTool(MemoryGraphPort graph, ContextRepository contexts, ObjectMapper mapper) {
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
            Long startSeq = null;
            Long endSeq = null;
            List<String> runIds = new ArrayList<>();
            if (contexts != null) {
                Long prevEpisodeEndId = graph.findLatestEpisodeEndItemId(
                        ctx.userId(), ctx.assistantId(), ctx.epoch()).orElse(null);
                Optional<ContextRangeBounds> bounds = contexts.findEpisodeRangeSince(
                        ctx.userId(), ctx.assistantId(), ctx.epoch(), prevEpisodeEndId);
                if (bounds.isEmpty()) {
                    bounds = contexts.findRunItemRange(ctx.userId(), ctx.assistantId(), ctx.runId());
                }
                if (bounds.isPresent()) {
                    ContextRangeBounds b = bounds.get();
                    epoch = b.epoch();
                    startItemId = b.startItemId();
                    endItemId = b.endItemId();
                    startSeq = b.startSeq();
                    endSeq = b.endSeq();
                    runIds.addAll(b.runIds());
                } else {
                    Long latest = contexts.findLatestItemId(ctx.userId(), ctx.assistantId(), ctx.epoch()).orElse(null);
                    startItemId = latest;
                    endItemId = latest;
                }
            }
            String currentRunStr = ctx.runId().toString();
            if (!runIds.contains(currentRunStr)) {
                runIds.add(currentRunStr);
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
                            startSeq,
                            endSeq,
                            List.copyOf(runIds)));
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("enabled", graph.isEnabled());
            out.put("episode", episodeView(saved));
            return ToolResult.ok(mapper.writeValueAsString(out));
        }
    }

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
}
