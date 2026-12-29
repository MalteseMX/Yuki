package app.maltese.yuki.runtime.stream;

import app.maltese.yuki.common.redis.RedisKeys;
import app.maltese.yuki.domain.agent.WsEventPublisher;
import app.maltese.yuki.domain.agent.WsEventType;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Publishes {@code camelCase} {@code WSEnvelope} frames onto Redis Pub/Sub
 * ({@code yuki:{env}:ws:user:{userId}}) for fan-out across stateless API WebSocket hubs.
 */
public final class RedisWsEventPublisher implements WsEventPublisher {

    private final StringRedisTemplate redis;
    private final RedisKeys keys;
    private final ObjectMapper mapper;
    private final Clock clock;

    public RedisWsEventPublisher(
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
    public void publishToUser(UUID userId, UUID assistantId, WsEventType eventType, String dataJson) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(eventType, "eventType");

        JsonNode dataNode = (dataJson == null || dataJson.isBlank())
                ? mapper.createObjectNode()
                : mapper.readTree(dataJson);

        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("id", UUID.randomUUID().toString());
        envelope.put("type", eventType.wireValue());
        envelope.put("ts", clock.instant().toString());
        if (assistantId != null) {
            envelope.put("assistantId", assistantId.toString());
        }
        envelope.put("data", dataNode);

        redis.convertAndSend(keys.wsUserChannel(userId), mapper.writeValueAsString(envelope));
    }
}
