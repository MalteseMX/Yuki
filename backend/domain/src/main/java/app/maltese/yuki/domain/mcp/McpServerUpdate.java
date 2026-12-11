package app.maltese.yuki.domain.mcp;

public record McpServerUpdate(
        String name,
        String endpoint,
        String headersEnc,
        String keyVersion,
        Boolean hasAuth,
        Boolean enabled,
        String cachedToolsJson
) {
}
