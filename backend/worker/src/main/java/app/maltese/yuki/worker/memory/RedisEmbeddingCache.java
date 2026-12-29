package app.maltese.yuki.worker.memory;

import app.maltese.yuki.common.redis.RedisKeys;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.memory.EmbeddingCachePort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.time.Duration;
import java.util.Base64;
import java.util.Optional;

/**
 * Redis-backed 24-hour embedding vector cache ({@code yuki:{env}:embed:cache:{sha256}})
 * storing compact Base64 IEEE-754 float arrays.
 */
public final class RedisEmbeddingCache implements EmbeddingCachePort {

    private static final Logger log = LoggerFactory.getLogger(RedisEmbeddingCache.class);
    private static final Duration CACHE_TTL = Duration.ofHours(24);

    private final StringRedisTemplate redis;
    private final RedisKeys keys;

    public RedisEmbeddingCache(StringRedisTemplate redis, RedisKeys keys) {
        this.redis = DomainPreconditions.requireNonNull(redis, "redis");
        this.keys = DomainPreconditions.requireNonNull(keys, "keys");
    }

    @Override
    public Optional<float[]> get(String sha256Hex) {
        if (sha256Hex == null || sha256Hex.isBlank()) {
            return Optional.empty();
        }
        try {
            String raw = redis.opsForValue().get(keys.embeddingCache(sha256Hex));
            if (raw == null || raw.isBlank()) {
                return Optional.empty();
            }
            byte[] bytes = Base64.getDecoder().decode(raw);
            if (bytes.length % Float.BYTES != 0) {
                return Optional.empty();
            }
            FloatBuffer fb = ByteBuffer.wrap(bytes).asFloatBuffer();
            float[] vector = new float[fb.remaining()];
            fb.get(vector);
            return Optional.of(vector);
        } catch (RuntimeException ex) {
            log.debug("Failed to read embedding vector from Redis cache: {}", ex.getMessage());
            return Optional.empty();
        }
    }

    @Override
    public void put(String sha256Hex, float[] vector) {
        if (sha256Hex == null || sha256Hex.isBlank() || vector == null || vector.length == 0) {
            return;
        }
        try {
            ByteBuffer bb = ByteBuffer.allocate(vector.length * Float.BYTES);
            for (float v : vector) {
                bb.putFloat(v);
            }
            String encoded = Base64.getEncoder().encodeToString(bb.array());
            redis.opsForValue().set(keys.embeddingCache(sha256Hex), encoded, CACHE_TTL);
        } catch (RuntimeException ex) {
            log.debug("Failed to write embedding vector to Redis cache: {}", ex.getMessage());
        }
    }
}
