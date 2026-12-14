package app.maltese.yuki.execution.search;

import app.maltese.yuki.domain.shared.JsonObject;
import app.maltese.yuki.domain.tool.ProgramAccess;
import app.maltese.yuki.domain.tool.ToolExecContext;
import app.maltese.yuki.domain.tool.ToolHandler;
import app.maltese.yuki.domain.tool.ToolResult;
import app.maltese.yuki.domain.tool.ToolRisk;
import app.maltese.yuki.domain.tool.ToolSpec;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Live web search tool powered by Tavily Search API ({@code POST /search}) with
 * support for hot-reloaded provider credentials and result caching.
 */
public final class TavilySearchTool implements ToolHandler {

    public static final String TOOL_NAME = "web_search";
    public static final String DEFAULT_ENDPOINT = "https://api.tavily.com/search";

    public record TavilyConfig(String apiKey, String endpoint, int timeoutSeconds, int cacheTtlSeconds) {
        public TavilyConfig {
            apiKey = apiKey == null ? "" : apiKey.trim();
            endpoint = normalizeEndpoint(endpoint);
            timeoutSeconds = timeoutSeconds <= 0 ? 20 : Math.min(timeoutSeconds, 120);
            cacheTtlSeconds = Math.max(0, cacheTtlSeconds);
        }

        private static String normalizeEndpoint(String raw) {
            if (raw == null || raw.isBlank()) {
                return DEFAULT_ENDPOINT;
            }
            String trimmed = raw.trim();
            while (trimmed.endsWith("/")) {
                trimmed = trimmed.substring(0, trimmed.length() - 1);
            }
            return trimmed.endsWith("/search") ? trimmed : trimmed + "/search";
        }
    }

    private record CachedSearch(String payloadJson, Instant expiresAt) {
    }

    private static final ToolSpec SPEC = new ToolSpec(
            TOOL_NAME,
            "Search the live web using Tavily for up-to-date facts, documentation, and news.",
            new JsonObject("""
                    {
                      "type": "object",
                      "properties": {
                        "query": { "type": "string", "description": "Search query string" },
                        "maxResults": { "type": "integer", "description": "Maximum results to return (1..10)" },
                        "searchDepth": { "type": "string", "enum": ["basic", "advanced"] }
                      },
                      "required": ["query"]
                    }
                    """),
            ToolRisk.SAFE,
            ProgramAccess.READ);

    private static final int MAX_CACHE_ENTRIES = 256;

    private final Supplier<TavilyConfig> configSupplier;
    private final HttpClient httpClient;
    private final ObjectMapper mapper;
    private final ConcurrentHashMap<String, CachedSearch> cache = new ConcurrentHashMap<>();

    public TavilySearchTool(String apiKey, String endpoint, HttpClient httpClient, ObjectMapper mapper) {
        this(() -> new TavilyConfig(apiKey, endpoint, 20, 0), httpClient, mapper);
    }

    public TavilySearchTool(Supplier<TavilyConfig> configSupplier, HttpClient httpClient, ObjectMapper mapper) {
        this.configSupplier = configSupplier == null
                ? () -> new TavilyConfig("", DEFAULT_ENDPOINT, 20, 0)
                : configSupplier;
        this.httpClient = httpClient == null
                ? HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build()
                : httpClient;
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
    }

    @Override
    public ToolSpec spec() {
        return SPEC;
    }

    @Override
    public ToolResult execute(ToolExecContext context, String argumentsJson) {
        TavilyConfig config = configSupplier.get();
        if (config == null || config.apiKey().isBlank()) {
            return ToolResult.failed("Tavily web_search is not configured (configure Tavily provider in Admin Console)");
        }
        JsonNode root = mapper.readTree(argumentsJson);
        String query = root.has("query") && !root.get("query").isNull() ? root.get("query").asString().trim() : "";
        if (query.isBlank()) {
            return ToolResult.failed("query must not be blank");
        }
        int maxResults = root.has("maxResults") && root.get("maxResults").isNumber()
                ? Math.max(1, Math.min(10, root.get("maxResults").asInt()))
                : 5;
        String depth = root.has("searchDepth") && !root.get("searchDepth").isNull()
                ? root.get("searchDepth").asString().trim()
                : "basic";

        String cacheKey = depth + ":" + maxResults + ":" + query.toLowerCase();
        Instant now = Instant.now();
        if (config.cacheTtlSeconds() > 0) {
            CachedSearch hit = cache.get(cacheKey);
            if (hit != null && hit.expiresAt().isAfter(now)) {
                return ToolResult.ok(hit.payloadJson());
            }
        }

        Map<String, Object> reqBody = new LinkedHashMap<>();
        reqBody.put("api_key", config.apiKey());
        reqBody.put("query", query);
        reqBody.put("max_results", maxResults);
        reqBody.put("search_depth", depth);
        reqBody.put("include_answer", true);

        HttpRequest request = HttpRequest.newBuilder(URI.create(config.endpoint()))
                .timeout(Duration.ofSeconds(config.timeoutSeconds()))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(reqBody)))
                .build();

        try {
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                return ToolResult.failed("Tavily search failed with HTTP " + response.statusCode());
            }
            JsonNode respJson = mapper.readTree(response.body());
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("query", query);
            if (respJson.has("answer") && !respJson.get("answer").isNull()) {
                out.put("answer", respJson.get("answer").asString());
            }
            List<Map<String, Object>> results = new ArrayList<>();
            JsonNode items = respJson.get("results");
            if (items != null && items.isArray()) {
                for (JsonNode item : items) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("title", text(item, "title"));
                    row.put("url", text(item, "url"));
                    row.put("content", text(item, "content"));
                    results.add(row);
                }
            }
            out.put("results", results);
            String payload = mapper.writeValueAsString(out);
            if (config.cacheTtlSeconds() > 0) {
                if (cache.size() >= MAX_CACHE_ENTRIES) {
                    cache.clear();
                }
                cache.put(cacheKey, new CachedSearch(payload, now.plusSeconds(config.cacheTtlSeconds())));
            }
            return ToolResult.ok(payload);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return ToolResult.failed("Tavily search interrupted");
        } catch (IOException ex) {
            return ToolResult.failed("Tavily search transport error: " + ex.getMessage());
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode child = node.get(field);
        return (child == null || child.isNull()) ? "" : child.asString();
    }
}
