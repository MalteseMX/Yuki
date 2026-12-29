package app.maltese.yuki.execution.memory;

import app.maltese.yuki.domain.agent.ContextGrepRequest;
import app.maltese.yuki.domain.agent.ContextHistoryPage;
import app.maltese.yuki.domain.agent.ContextItem;
import app.maltese.yuki.domain.agent.ContextItemType;
import app.maltese.yuki.domain.agent.ContextRepository;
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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

import static app.maltese.yuki.execution.memory.MemoryToolJson.intOrDefault;
import static app.maltese.yuki.execution.memory.MemoryToolJson.nullableInt;
import static app.maltese.yuki.execution.memory.MemoryToolJson.nullableLong;
import static app.maltese.yuki.execution.memory.MemoryToolJson.readJsonQuietly;
import static app.maltese.yuki.execution.memory.MemoryToolJson.stringArray;
import static app.maltese.yuki.execution.memory.MemoryToolJson.text;

/**
 * PostgreSQL progressive context recall and zero-tokenizer grep tools:
 * {@code context_history_fetch}, {@code context_item_read}, and {@code context_grep}.
 */
final class ContextRecallTools {

    static final int HISTORY_MAX_ITEMS = 20;
    static final int HISTORY_MAX_CHARS = 6_000;
    static final int TOOL_OUTPUT_PREVIEW_CHARS = 500;
    static final int ITEM_READ_DEFAULT_LIMIT = 4_000;
    static final int ITEM_READ_MAX_LIMIT = 16_000;
    static final int GREP_SNIPPET_RADIUS = 140;

    private ContextRecallTools() {
    }

    static List<ToolSpec> specs() {
        return List.of(HistoryFetchTool.SPEC, ItemReadTool.SPEC, GrepTool.SPEC);
    }

    static void register(ToolRegistry registry, ContextRepository contexts, ObjectMapper mapper) {
        if (contexts == null) {
            return;
        }
        registry.register(new HistoryFetchTool(contexts, mapper));
        registry.register(new ItemReadTool(contexts, mapper));
        registry.register(new GrepTool(contexts, mapper));
    }

    private static final class HistoryFetchTool implements ToolHandler {
        private static final ToolSpec SPEC = new ToolSpec(
                "context_history_fetch",
                "Cursor-paginated recall of raw past conversation items and tool calls/outputs from PostgreSQL "
                        + "using anchors returned by memory_graph_search (epoch, startItemId, endItemId, runId). "
                        + "Excludes internal reasoning and system reminders. Long tool outputs are previewed with "
                        + "truncated=true; use context_item_read(itemId) to inspect them in full.",
                new RawJson("""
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

        HistoryFetchTool(ContextRepository contexts, ObjectMapper mapper) {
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

            Map<String, String> toolNameByCallId = new HashMap<>();
            Set<String> unresolvedOutputCallIds = new LinkedHashSet<>();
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
            for (ContextItem item : page.items()) {
                if (item.itemType() == ContextItemType.FUNCTION_CALL_OUTPUT) {
                    JsonNode p = readJsonQuietly(mapper, item.payloadJson());
                    String cid = text(p, "call_id");
                    if (!cid.isBlank() && !toolNameByCallId.containsKey(cid)) {
                        unresolvedOutputCallIds.add(cid);
                    }
                }
            }
            if (!unresolvedOutputCallIds.isEmpty()) {
                toolNameByCallId.putAll(contexts.findToolNamesByCallIds(
                        ctx.userId(), ctx.assistantId(), unresolvedOutputCallIds));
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

    private static final class ItemReadTool implements ToolHandler {
        private static final ToolSpec SPEC = new ToolSpec(
                "context_item_read",
                "Read a specific context item (such as a large FUNCTION_CALL_OUTPUT) by itemId in O(1) chunks "
                        + "using offset/limit or jumping to a keyword.",
                new RawJson("""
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

        ItemReadTool(ContextRepository contexts, ObjectMapper mapper) {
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

    private static final class GrepTool implements ToolHandler {
        private static final ToolSpec SPEC = new ToolSpec(
                "context_grep",
                "Zero-tokenizer multi-pattern OR substring or regex search across past conversation messages, "
                        + "tool calls, and tool outputs (excluding internal reasoning and system reminders). "
                        + "Tool outputs and logs often appear in English, Pinyin, abbreviations, or code identifiers: "
                        + "pass Chinese/English/Pinyin/alias variants together in patterns (e.g. [\"上海\", \"shanghai\", \"cn-east\"]).",
                new RawJson("""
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

        GrepTool(ContextRepository contexts, ObjectMapper mapper) {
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
                m.put("snippet", buildSnippet(text, patterns, regex));
                m.put("createdAt", item.createdAt().toString());
                matches.add(m);
            }
            return ToolResult.ok(mapper.writeValueAsString(Map.of("matches", matches)));
        }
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

    private static String buildSnippet(String text, List<String> patterns, boolean regex) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        int matchIdx = -1;
        if (regex) {
            for (String p : patterns) {
                try {
                    Matcher matcher = Pattern.compile(p, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE).matcher(text);
                    if (matcher.find() && (matchIdx < 0 || matcher.start() < matchIdx)) {
                        matchIdx = matcher.start();
                    }
                } catch (PatternSyntaxException ignored) {
                    // fall back to literal scan below if Java regex syntax differs from PG regex
                }
            }
        }
        if (matchIdx < 0) {
            String lower = text.toLowerCase(Locale.ROOT);
            for (String p : patterns) {
                int idx = lower.indexOf(p.toLowerCase(Locale.ROOT));
                if (idx >= 0 && (matchIdx < 0 || idx < matchIdx)) {
                    matchIdx = idx;
                }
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
}
