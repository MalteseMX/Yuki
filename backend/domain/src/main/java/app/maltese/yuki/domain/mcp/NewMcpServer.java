package app.maltese.yuki.domain.mcp;

import app.maltese.yuki.common.id.UuidV7;
import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.util.UUID;

public record NewMcpServer(
        UUID id,
        UUID userId,
        String name,
        String endpoint,
        String headersEnc,
        String keyVersion,
        boolean hasAuth,
        boolean enabled
) {

    public NewMcpServer {
        id = id == null ? UuidV7.next() : id;
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonBlank(name, "name");
        DomainPreconditions.requireNonBlank(endpoint, "endpoint");
        headersEnc = headersEnc == null ? "" : headersEnc;
        keyVersion = (keyVersion == null || keyVersion.isBlank()) ? "v1" : keyVersion;
    }
}
