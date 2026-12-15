package app.maltese.yuki.api.desktop;

import app.maltese.yuki.common.redis.RedisKeys;
import app.maltese.yuki.domain.desktop.DesktopTicketStore;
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
 * Redis-backed {@link DesktopTicketStore} shared with the stateless {@code desktop-gateway}:
 * writes ticket hashes to {@code yuki:{env}:desktop:ticket:{token}} with TTL and publishes
 * eviction messages to {@code yuki:{env}:desktop:evict}.
 */
public final class RedisDesktopTicketStore implements DesktopTicketStore {

    private static final Logger log = LoggerFactory.getLogger(RedisDesktopTicketStore.class);

    private final StringRedisTemplate redis;
    private final RedisKeys keys;
    private final ObjectMapper mapper;
    private final Clock clock;

    public RedisDesktopTicketStore(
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

        String ticketKey = keys.desktopTicket(ticket.token());
        Map<String, String> hash = new LinkedHashMap<>();
        hash.put("token", ticket.token());
        hash.put("userId", ticket.userId().toString());
        hash.put("assistantId", ticket.assistantId().toString());
        hash.put("sandboxId", ticket.sandboxId().toString());
        hash.put("externalId", ticket.externalId());
        hash.put("upstreamBaseUrl", ticket.upstreamBaseUrl());
        hash.put("trafficToken", ticket.trafficToken());
        hash.put("expiresAt", ticket.expiresAt().toString());

        redis.opsForHash().putAll(ticketKey, hash);
        redis.expire(ticketKey, effectiveTtl);

        String assistantIndexKey = keys.desktopAssistantTickets(ticket.assistantId());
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
            ticketKey = keys.desktopTicket(token);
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
                    expiresAt));
        } catch (RuntimeException ex) {
            log.warn("Malformed Redis desktop ticket {}: {}", ticketKey, ex.getMessage());
            return Optional.empty();
        }
    }

    @Override
    public void revokeAndEvict(UUID userId, UUID assistantId, String reason) {
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        String assistantIndexKey = keys.desktopAssistantTickets(assistantId);
        Set<String> tokens = redis.opsForSet().members(assistantIndexKey);
        if (tokens != null && !tokens.isEmpty()) {
            for (String token : tokens) {
                try {
                    redis.delete(keys.desktopTicket(token));
                } catch (RuntimeException ignored) {
                }
            }
        }
        redis.delete(assistantIndexKey);

        Map<String, Object> payload = new LinkedHashMap<>();
        if (userId != null) {
            payload.put("userId", userId.toString());
        }
        payload.put("assistantId", assistantId.toString());
        payload.put("reason", (reason == null || reason.isBlank()) ? "desktop_evicted" : reason.trim());
        String json = mapper.writeValueAsString(payload);
        redis.convertAndSend(keys.desktopEvictChannel(), json);
    }

    private static String str(Object value) {
        return value == null ? "" : value.toString().trim();
    }
}
