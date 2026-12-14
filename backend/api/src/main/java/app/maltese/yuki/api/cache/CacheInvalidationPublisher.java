package app.maltese.yuki.api.cache;

import app.maltese.yuki.common.redis.RedisKeys;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.Map;

/**
 * Publishes lightweight cache invalidation notices onto Redis Pub/Sub
 * ({@code yuki:{env}:cache:invalidate}) so all {@code api} and {@code worker} nodes
 * evict their local Caffeine caches within milliseconds.
 */
public final class CacheInvalidationPublisher {

    private static final Logger log = LoggerFactory.getLogger(CacheInvalidationPublisher.class);

    public static final String SCOPE_MODEL_CATALOG = "model_catalog";
    public static final String SCOPE_ASSISTANT_TEMPLATES = "assistant_templates";
    public static final String SCOPE_SYSTEM_SETTINGS = "system_settings";
    public static final String SCOPE_ALL = "all";

    private final StringRedisTemplate redis;
    private final RedisKeys redisKeys;
    private final ObjectMapper mapper;

    public CacheInvalidationPublisher(StringRedisTemplate redis, RedisKeys redisKeys, ObjectMapper mapper) {
        this.redis = redis;
        this.redisKeys = redisKeys;
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
    }

    public void publish(String scope) {
        if (redis == null || redisKeys == null) {
            return;
        }
        try {
            String payload = mapper.writeValueAsString(Map.of(
                    "scope", scope == null || scope.isBlank() ? SCOPE_ALL : scope,
                    "ts", Instant.now().toString()));
            redis.convertAndSend(redisKeys.cacheInvalidateChannel(), payload);
        } catch (RuntimeException ex) {
            log.warn("Failed to publish cache invalidation for scope={}: {}", scope, ex.getMessage());
        }
    }
}
