package app.maltese.yuki.domain.mcp;

import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.time.Instant;
import java.util.UUID;

/**
 * User-configured personal HTTP MCP server stored in {@code mcp_servers}.
 */
public record McpServer(
        UUID id,
        UUID userId,
        String name,
        String transport,
        String endpoint,
        String argsJson,
        String headersEnc,
        String keyVersion,
        boolean hasAuth,
        boolean enabled,
        String cachedToolsJson,
        Instant createdAt,
        Instant updatedAt
) {

    public McpServer {
        DomainPreconditions.requireNonNull(id, "id");
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonBlank(name, "name");
        transport = (transport == null || transport.isBlank()) ? "http" : transport;
        DomainPreconditions.requireNonBlank(endpoint, "endpoint");
        argsJson = (argsJson == null || argsJson.isBlank()) ? "[]" : argsJson;
        headersEnc = headersEnc == null ? "" : headersEnc;
        keyVersion = (keyVersion == null || keyVersion.isBlank()) ? "v1" : keyVersion;
        cachedToolsJson = (cachedToolsJson == null || cachedToolsJson.isBlank()) ? "[]" : cachedToolsJson;
        DomainPreconditions.requireNonNull(createdAt, "createdAt");
        DomainPreconditions.requireNonNull(updatedAt, "updatedAt");
    }
}
