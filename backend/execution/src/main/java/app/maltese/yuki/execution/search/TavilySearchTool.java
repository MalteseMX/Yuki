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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Live web search tool powered by Tavily Search API ({@code POST /search}).
 */
public final class TavilySearchTool implements ToolHandler {

    public static final String TOOL_NAME = "web_search";
    private static final String DEFAULT_ENDPOINT = "https://api.tavily.com/search";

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

    private final String apiKey;
    private final String endpoint;
    private final HttpClient httpClient;
    private final ObjectMapper mapper;

    public TavilySearchTool(String apiKey, String endpoint, HttpClient httpClient, ObjectMapper mapper) {
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.endpoint = (endpoint == null || endpoint.isBlank()) ? DEFAULT_ENDPOINT : endpoint.trim();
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
        if (apiKey.isBlank()) {
            return ToolResult.failed("Tavily web_search is not configured (missing yuki.tavily.api-key)");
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

        Map<String, Object> reqBody = new LinkedHashMap<>();
        reqBody.put("api_key", apiKey);
        reqBody.put("query", query);
        reqBody.put("max_results", maxResults);
        reqBody.put("search_depth", depth);
        reqBody.put("include_answer", true);

        HttpRequest request = HttpRequest.newBuilder(URI.create(endpoint))
                .timeout(Duration.ofSeconds(20))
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
            return ToolResult.ok(mapper.writeValueAsString(out));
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
