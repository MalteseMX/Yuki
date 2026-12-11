package app.maltese.yuki.execution.mcp;

import app.maltese.yuki.common.crypto.CredentialCipher;
import app.maltese.yuki.common.crypto.EncryptedSecret;
import app.maltese.yuki.domain.mcp.McpServer;
import app.maltese.yuki.domain.mcp.McpServerRepository;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.JsonObject;
import app.maltese.yuki.domain.tool.ProgramAccess;
import app.maltese.yuki.domain.tool.ToolResult;
import app.maltese.yuki.domain.tool.ToolRisk;
import app.maltese.yuki.domain.tool.ToolSpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Streamable HTTP JSON-RPC 2.0 MCP client supporting {@code tools/list} discovery and
 * {@code tools/call} invocation with AES-256-GCM decrypted auth headers and SSRF guards.
 */
public final class HttpMcpClient {

    public static final String TOOL_PREFIX = "mcp__";
    private static final Logger log = LoggerFactory.getLogger(HttpMcpClient.class);

    private final McpServerRepository repository;
    private final CredentialCipher cipher;
    private final HttpClient httpClient;
    private final ObjectMapper mapper;
    private final boolean allowPrivateEndpoints;

    public HttpMcpClient(
            McpServerRepository repository,
            CredentialCipher cipher,
            HttpClient httpClient,
            ObjectMapper mapper,
            boolean allowPrivateEndpoints) {
        this.repository = DomainPreconditions.requireNonNull(repository, "repository");
        this.cipher = cipher;
        this.httpClient = httpClient == null
                ? HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build()
                : httpClient;
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
        this.allowPrivateEndpoints = allowPrivateEndpoints;
    }

    public HttpMcpClient(McpServerRepository repository, CredentialCipher cipher, ObjectMapper mapper) {
        this(repository, cipher, null, mapper, false);
    }

    public String discoverToolsJson(McpServer server) {
        DomainPreconditions.requireNonNull(server, "server");
        validateEndpoint(server.endpoint());
        JsonNode result = rpcCall(server, "tools/list", Map.of());
        JsonNode tools = result.get("tools");
        if (tools == null || !tools.isArray()) {
            return "[]";
        }
        return mapper.writeValueAsString(tools);
    }

    public List<ToolSpec> listUserToolSpecs(UUID userId) {
        List<McpServer> servers = repository.listByUser(userId, true);
        List<ToolSpec> specs = new ArrayList<>();
        for (McpServer server : servers) {
            String slug = serverSlug(server);
            try {
                JsonNode arr = mapper.readTree(server.cachedToolsJson());
                if (arr != null && arr.isArray()) {
                    for (JsonNode t : arr) {
                        String rawName = t.has("name") ? t.get("name").asString() : "";
                        if (rawName.isBlank()) {
                            continue;
                        }
                        String desc = t.has("description") && !t.get("description").isNull()
                                ? t.get("description").asString()
                                : "MCP tool from " + server.name();
                        JsonNode schemaNode = t.get("inputSchema");
                        String schemaRaw = (schemaNode == null || schemaNode.isNull())
                                ? "{\"type\":\"object\",\"properties\":{}}"
                                : mapper.writeValueAsString(schemaNode);
                        specs.add(new ToolSpec(
                                TOOL_PREFIX + slug + "__" + rawName,
                                "[" + server.name() + "] " + desc,
                                new JsonObject(schemaRaw),
                                ToolRisk.REVIEW_REQUIRED,
                                ProgramAccess.NONE));
                    }
                }
            } catch (Exception ex) {
                log.warn("Skipping malformed cached tools JSON for MCP server {}: {}", server.id(), ex.getMessage());
            }
        }
        return specs;
    }

    public ToolResult invokeQualifiedTool(UUID userId, String qualifiedName, String argumentsJson) {
        if (qualifiedName == null || !qualifiedName.startsWith(TOOL_PREFIX)) {
            return ToolResult.failed("Invalid MCP tool name: " + qualifiedName);
        }
        String rest = qualifiedName.substring(TOOL_PREFIX.length());
        int sep = rest.indexOf("__");
        if (sep <= 0 || sep + 2 >= rest.length()) {
            return ToolResult.failed("Malformed MCP tool name: " + qualifiedName);
        }
        String slug = rest.substring(0, sep);
        String toolName = rest.substring(sep + 2);

        McpServer target = repository.listByUser(userId, true).stream()
                .filter(s -> serverSlug(s).equals(slug))
                .findFirst()
                .orElse(null);
        if (target == null) {
            return ToolResult.failed("Enabled MCP server not found for slug: " + slug);
        }

        try {
            validateEndpoint(target.endpoint());
            Object parsedArgs = mapper.readValue(
                    (argumentsJson == null || argumentsJson.isBlank()) ? "{}" : argumentsJson, Object.class);
            Map<String, Object> params = new LinkedHashMap<>();
            params.put("name", toolName);
            params.put("arguments", parsedArgs);
            JsonNode result = rpcCall(target, "tools/call", params);
            boolean isError = result.has("isError") && result.get("isError").asBoolean(false);
            String rendered = extractMcpContent(result);
            return isError ? ToolResult.failed(rendered) : ToolResult.ok(rendered);
        } catch (Exception ex) {
            return ToolResult.failed("MCP tool invocation failed: " + ex.getMessage());
        }
    }

    public void validateEndpoint(String endpoint) {
        URI uri = URI.create(DomainPreconditions.requireNonBlank(endpoint, "endpoint").trim());
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!"http".equals(scheme) && !"https".equals(scheme)) {
            throw new IllegalArgumentException("MCP endpoint must use http or https");
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw new IllegalArgumentException("MCP endpoint host is missing");
        }
        if (allowPrivateEndpoints) {
            return;
        }
        try {
            for (InetAddress addr : InetAddress.getAllByName(host)) {
                if (addr.isAnyLocalAddress()
                        || addr.isLoopbackAddress()
                        || addr.isLinkLocalAddress()
                        || addr.isSiteLocalAddress()
                        || addr.isMulticastAddress()) {
                    throw new IllegalArgumentException("MCP endpoint resolves to forbidden private/local address");
                }
            }
        } catch (IOException ex) {
            throw new IllegalArgumentException("Cannot resolve MCP endpoint host: " + host, ex);
        }
    }

    private JsonNode rpcCall(McpServer server, String method, Map<String, Object> params) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("jsonrpc", "2.0");
        body.put("id", UUID.randomUUID().toString());
        body.put("method", method);
        body.put("params", params);

        HttpRequest.Builder reqBuilder = HttpRequest.newBuilder(URI.create(server.endpoint()))
                .timeout(Duration.ofSeconds(20))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)));

        if (server.hasAuth() && !server.headersEnc().isBlank() && cipher != null) {
            String rawHeaders = cipher.decrypt(new EncryptedSecret(server.headersEnc(), server.keyVersion()));
            JsonNode headersNode = mapper.readTree(rawHeaders);
            if (headersNode != null && headersNode.isObject()) {
                for (Map.Entry<String, JsonNode> entry : headersNode.properties()) {
                    if (!entry.getValue().isNull()) {
                        reqBuilder.header(entry.getKey(), entry.getValue().asString());
                    }
                }
            }
        }

        try {
            HttpResponse<String> resp = httpClient.send(reqBuilder.build(), HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                throw new IllegalStateException("MCP HTTP status " + resp.statusCode());
            }
            JsonNode root = mapper.readTree(resp.body());
            if (root.has("error") && !root.get("error").isNull()) {
                throw new IllegalStateException("MCP RPC error: " + root.get("error").toString());
            }
            return root.has("result") ? root.get("result") : mapper.createObjectNode();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted during MCP request", ex);
        } catch (IOException ex) {
            throw new IllegalStateException("MCP transport error: " + ex.getMessage(), ex);
        }
    }

    private String extractMcpContent(JsonNode result) {
        JsonNode content = result.get("content");
        if (content != null && content.isArray()) {
            StringBuilder sb = new StringBuilder();
            for (JsonNode part : content) {
                if (part.has("text") && !part.get("text").isNull()) {
                    if (!sb.isEmpty()) {
                        sb.append('\n');
                    }
                    sb.append(part.get("text").asString());
                }
            }
            if (!sb.isEmpty()) {
                return sb.toString();
            }
        }
        return mapper.writeValueAsString(result);
    }

    public static String serverSlug(McpServer server) {
        String cleaned = server.name().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_");
        cleaned = cleaned.replaceAll("^_+|_+$", "");
        if (cleaned.isBlank()) {
            cleaned = "srv";
        }
        String suffix = server.id().toString().substring(0, 6);
        return cleaned + "_" + suffix;
    }
}
