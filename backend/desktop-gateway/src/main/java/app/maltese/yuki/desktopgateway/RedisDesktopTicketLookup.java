package app.maltese.yuki.desktopgateway;

import app.maltese.yuki.common.redis.RedisKeys;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Resolves short-lived viewer tickets directly from Redis Hash {@code yuki:{env}:desktop:ticket:{token}}.
 */
public final class RedisDesktopTicketLookup implements DesktopTicketLookup {

    private static final Logger log = LoggerFactory.getLogger(RedisDesktopTicketLookup.class);

    private final StringRedisTemplate redis;
    private final RedisKeys keys;
    private final Clock clock;

    public RedisDesktopTicketLookup(StringRedisTemplate redis, RedisKeys keys, Clock clock) {
        this.redis = Objects.requireNonNull(redis, "redis");
        this.keys = Objects.requireNonNull(keys, "keys");
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    @Override
    public Optional<ResolvedDesktopTicket> resolve(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        String key;
        try {
            key = keys.desktopTicket(token);
        } catch (IllegalArgumentException ex) {
            return Optional.empty();
        }

        Map<Object, Object> entries = redis.opsForHash().entries(key);
        if (entries == null || entries.isEmpty()) {
            return Optional.empty();
        }

        try {
            UUID userId = UUID.fromString(str(entries.get("userId")));
            UUID assistantId = UUID.fromString(str(entries.get("assistantId")));
            UUID sandboxId = UUID.fromString(str(entries.get("sandboxId")));
            String externalId = str(entries.get("externalId"));
            String upstreamBaseUrl = str(entries.get("upstreamBaseUrl"));
            String trafficToken = str(entries.get("trafficToken"));
            Instant expiresAt = Instant.parse(str(entries.get("expiresAt")));
            if (upstreamBaseUrl.isBlank() || trafficToken.isBlank()) {
                return Optional.empty();
            }
            ResolvedDesktopTicket ticket = new ResolvedDesktopTicket(
                    token.trim(),
                    userId,
                    assistantId,
                    sandboxId,
                    externalId,
                    upstreamBaseUrl,
                    trafficToken,
                    expiresAt);
            if (ticket.isExpired(clock.instant())) {
                return Optional.empty();
            }
            return Optional.of(ticket);
        } catch (RuntimeException ex) {
            log.warn("Malformed desktop ticket hash for key {}: {}", key, ex.getMessage());
            return Optional.empty();
        }
    }

    private static String str(Object value) {
        return value == null ? "" : value.toString().trim();
    }
}
