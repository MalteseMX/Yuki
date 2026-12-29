package app.maltese.yuki.runtime.browser;

import app.maltese.yuki.common.redis.RedisKeys;
import app.maltese.yuki.domain.browser.BrowserTicketStore;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Shared Redis {@link BrowserTicketStore} matching the exact hash and Pub/Sub schema
 * consumed by the stateless {@code browser-gateway}.
 */
public final class RedisBrowserTicketStore implements BrowserTicketStore {

    private static final Logger log = LoggerFactory.getLogger(RedisBrowserTicketStore.class);

    private final StringRedisTemplate redis;
    private final RedisKeys keys;
    private final ObjectMapper mapper;
    private final Clock clock;

    public RedisBrowserTicketStore(
            StringRedisTemplate redis,
            RedisKeys keys,
            ObjectMapper mapper,
            Clock clock) {
        this.redis = DomainPreconditions.requireNonNull(redis, "redis");
        this.keys = DomainPreconditions.requireNonNull(keys, "keys");
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    @Override
    public void saveTicket(TicketRecord ticket, Duration ttl) {
        DomainPreconditions.requireNonNull(ticket, "ticket");
        Duration effectiveTtl = (ttl == null || ttl.isZero() || ttl.isNegative())
                ? Duration.ofMinutes(10)
                : ttl;

        String ticketKey = keys.browserTicket(ticket.token());
        Map<String, String> hash = new LinkedHashMap<>();
        hash.put("token", ticket.token());
        hash.put("userId", ticket.userId().toString());
        hash.put("assistantId", ticket.assistantId().toString());
        hash.put("sandboxId", ticket.sandboxId().toString());
        hash.put("externalId", ticket.externalId());
        hash.put("upstreamBaseUrl", ticket.upstreamBaseUrl());
        hash.put("trafficToken", ticket.trafficToken());
        if (!ticket.e2bTrafficToken().isBlank()) {
            hash.put("e2bTrafficToken", ticket.e2bTrafficToken());
        }
        hash.put("expiresAt", ticket.expiresAt().toString());

        redis.opsForHash().putAll(ticketKey, hash);
        redis.expire(ticketKey, effectiveTtl);

        String assistantIndexKey = keys.browserAssistantTickets(ticket.assistantId());
        redis.opsForSet().add(assistantIndexKey, ticket.token());
        redis.expire(assistantIndexKey, effectiveTtl);
    }

    @Override
    public Optional<TicketRecord> findTicket(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        String ticketKey;
        try {
            ticketKey = keys.browserTicket(token);
        } catch (IllegalArgumentException ex) {
            return Optional.empty();
        }

        Map<Object, Object> entries = redis.opsForHash().entries(ticketKey);
        if (entries == null || entries.isEmpty()) {
            return Optional.empty();
        }
        try {
            Instant expiresAt = Instant.parse(str(entries.get("expiresAt")));
            if (!expiresAt.isAfter(clock.instant())) {
                return Optional.empty();
            }
            return Optional.of(new TicketRecord(
                    token.trim(),
                    UUID.fromString(str(entries.get("userId"))),
                    UUID.fromString(str(entries.get("assistantId"))),
                    UUID.fromString(str(entries.get("sandboxId"))),
                    str(entries.get("externalId")),
                    str(entries.get("upstreamBaseUrl")),
                    str(entries.get("trafficToken")),
                    str(entries.get("e2bTrafficToken")),
                    expiresAt));
        } catch (RuntimeException ex) {
            log.warn("Malformed Redis browser ticket (prefix={}): {}",
                    token.length() > 6 ? token.substring(0, 6) : "***", ex.getMessage());
            return Optional.empty();
        }
    }

    @Override
    public void revokeAndEvict(UUID userId, UUID assistantId, String reason) {
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        String assistantIndexKey = keys.browserAssistantTickets(assistantId);
        Set<String> tokens = redis.opsForSet().members(assistantIndexKey);
        if (tokens != null && !tokens.isEmpty()) {
            for (String token : tokens) {
                try {
                    redis.delete(keys.browserTicket(token));
                } catch (RuntimeException ex) {
                    log.debug("Failed to delete browser ticket during revoke: {}", ex.getMessage());
                }
            }
        }
        redis.delete(assistantIndexKey);

        Map<String, Object> payload = new LinkedHashMap<>();
        if (userId != null) {
            payload.put("userId", userId.toString());
        }
        payload.put("assistantId", assistantId.toString());
        payload.put("reason", (reason == null || reason.isBlank()) ? "browser_evicted" : reason.trim());
        String json = mapper.writeValueAsString(payload);
        redis.convertAndSend(keys.browserEvictChannel(), json);
    }

    private static String str(Object value) {
        return value == null ? "" : value.toString().trim();
    }
}
