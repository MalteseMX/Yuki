package app.maltese.yuki.api.mcp;

import app.maltese.yuki.common.id.UuidV7;
import app.maltese.yuki.api.error.ApiException;
import app.maltese.yuki.api.error.ErrorCode;
import app.maltese.yuki.common.crypto.CredentialCipher;
import app.maltese.yuki.common.crypto.EncryptedSecret;
import app.maltese.yuki.domain.mcp.McpServer;
import app.maltese.yuki.domain.mcp.McpServerRepository;
import app.maltese.yuki.domain.mcp.McpServerUpdate;
import app.maltese.yuki.domain.mcp.NewMcpServer;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.execution.mcp.HttpMcpClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class McpServerService {

    private static final Logger log = LoggerFactory.getLogger(McpServerService.class);

    public record McpServerView(
            UUID id,
            String name,
            String transport,
            String endpoint,
            boolean hasAuth,
            boolean enabled,
            JsonNode cachedTools,
            Instant createdAt,
            Instant updatedAt
    ) {
    }

    private final McpServerRepository repository;
    private final HttpMcpClient mcpClient;
    private final CredentialCipher cipher;
    private final ObjectMapper mapper;

    public McpServerService(
            McpServerRepository repository,
            HttpMcpClient mcpClient,
            CredentialCipher cipher,
            ObjectMapper mapper) {
        this.repository = DomainPreconditions.requireNonNull(repository, "repository");
        this.mcpClient = DomainPreconditions.requireNonNull(mcpClient, "mcpClient");
        this.cipher = DomainPreconditions.requireNonNull(cipher, "cipher");
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
    }

    public List<McpServerView> list(UUID userId) {
        return repository.listByUser(userId, false).stream().map(this::toView).toList();
    }

    public McpServerView create(
            UUID userId,
            String name,
            String endpoint,
            Map<String, String> headers,
            Boolean enabled,
            boolean discoverNow) {
        if (name == null || name.isBlank()) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "name must not be blank");
        }
        validateEndpoint(endpoint);

        String headersEnc = "";
        String keyVersion = cipher.keyVersion();
        boolean hasAuth = headers != null && !headers.isEmpty();
        if (hasAuth) {
            EncryptedSecret enc = cipher.encrypt(mapper.writeValueAsString(headers));
            headersEnc = enc.ciphertext();
            keyVersion = enc.keyVersion();
        }

        McpServer created = repository.create(new NewMcpServer(
                UuidV7.next(),
                userId,
                name.trim(),
                endpoint.trim(),
                headersEnc,
                keyVersion,
                hasAuth,
                enabled == null || enabled));

        if (discoverNow) {
            try {
                String toolsJson = mcpClient.discoverToolsJson(created);
                created = repository.update(userId, created.id(), new McpServerUpdate(
                        null, null, null, null, null, null, toolsJson)).orElse(created);
            } catch (RuntimeException ex) {
                log.warn("Initial MCP tool discovery failed for server {}: {}", created.id(), ex.getMessage());
            }
        }
        return toView(created);
    }

    public McpServerView update(
            UUID userId,
            UUID serverId,
            String name,
            String endpoint,
            Map<String, String> headers,
            Boolean enabled) {
        if (endpoint != null && !endpoint.isBlank()) {
            validateEndpoint(endpoint);
        }
        String headersEnc = null;
        String keyVersion = null;
        Boolean hasAuth = null;
        if (headers != null) {
            if (headers.isEmpty()) {
                headersEnc = "";
                hasAuth = false;
            } else {
                EncryptedSecret enc = cipher.encrypt(mapper.writeValueAsString(headers));
                headersEnc = enc.ciphertext();
                keyVersion = enc.keyVersion();
                hasAuth = true;
            }
        }
        McpServer updated = repository.update(userId, serverId, new McpServerUpdate(
                        name, endpoint, headersEnc, keyVersion, hasAuth, enabled, null))
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "MCP server not found"));
        return toView(updated);
    }

    public McpServerView refreshTools(UUID userId, UUID serverId) {
        McpServer server = repository.findById(userId, serverId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "MCP server not found"));
        String toolsJson;
        try {
            toolsJson = mcpClient.discoverToolsJson(server);
        } catch (RuntimeException ex) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR,
                    "Failed to discover MCP tools: " + ex.getMessage());
        }
        McpServer updated = repository.update(userId, serverId, new McpServerUpdate(
                        null, null, null, null, null, null, toolsJson))
                .orElse(server);
        return toView(updated);
    }

    public void delete(UUID userId, UUID serverId) {
        if (!repository.delete(userId, serverId)) {
            throw new ApiException(ErrorCode.NOT_FOUND, "MCP server not found");
        }
    }

    private void validateEndpoint(String endpoint) {
        try {
            mcpClient.validateEndpoint(endpoint);
        } catch (IllegalArgumentException ex) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, ex.getMessage());
        }
    }

    private McpServerView toView(McpServer s) {
        JsonNode tools;
        try {
            tools = mapper.readTree(s.cachedToolsJson());
        } catch (Exception ex) {
            tools = mapper.createArrayNode();
        }
        return new McpServerView(
                s.id(), s.name(), s.transport(), s.endpoint(), s.hasAuth(),
                s.enabled(), tools, s.createdAt(), s.updatedAt());
    }
}
