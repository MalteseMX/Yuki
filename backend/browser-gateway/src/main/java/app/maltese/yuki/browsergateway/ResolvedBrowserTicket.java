package app.maltese.yuki.browsergateway;

import java.net.URI;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Validated browser viewer ticket resolved from Redis Hash {@code yuki:{env}:browser:ticket:{token}}.
 */
public record ResolvedBrowserTicket(
        String token,
        UUID userId,
        UUID assistantId,
        UUID sandboxId,
        String externalId,
        String upstreamBaseUrl,
        String trafficToken,
        Instant expiresAt
) {
    public ResolvedBrowserTicket {
        Objects.requireNonNull(token, "token");
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(assistantId, "assistantId");
        Objects.requireNonNull(sandboxId, "sandboxId");
        externalId = externalId == null ? "" : externalId.trim();
        Objects.requireNonNull(upstreamBaseUrl, "upstreamBaseUrl");
        Objects.requireNonNull(trafficToken, "trafficToken");
        Objects.requireNonNull(expiresAt, "expiresAt");
    }

    public boolean isExpired(Instant now) {
        return !expiresAt.isAfter(now);
    }

    /**
     * Converts {@code http(s)://host:port} or {@code ws(s)://host:port} into an upstream
     * WebSocket URI for the requested daemon endpoint ({@code /ws/rfb} or {@code /ws/control}).
     */
    public URI toUpstreamWsUri(String endpointPath) {
        String base = upstreamBaseUrl.trim();
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        if (base.startsWith("https://")) {
            base = "wss://" + base.substring("https://".length());
        } else if (base.startsWith("http://")) {
            base = "ws://" + base.substring("http://".length());
        } else if (!base.startsWith("ws://") && !base.startsWith("wss://")) {
            base = "ws://" + base;
        }
        String suffix = endpointPath.startsWith("/") ? endpointPath : "/" + endpointPath;
        return URI.create(base + suffix);
    }
}
