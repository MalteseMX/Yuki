package app.maltese.yuki.runtime.media;

import app.maltese.yuki.common.id.UuidV7;
import app.maltese.yuki.common.redis.RedisKeys;
import app.maltese.yuki.domain.media.EphemeralMediaStore;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Redis-backed TTL store for short-lived multimodal inspection artifacts (browser screenshots,
 * workspace images/PDFs/audio) so tool inspection never pollutes persistent object storage.
 */
public final class RedisEphemeralMediaStore implements EphemeralMediaStore {

    private static final Logger log = LoggerFactory.getLogger(RedisEphemeralMediaStore.class);

    private final StringRedisTemplate redis;
    private final RedisKeys keys;
    private final ObjectMapper mapper;

    public RedisEphemeralMediaStore(
            StringRedisTemplate redis,
            RedisKeys keys,
            ObjectMapper mapper) {
        this.redis = DomainPreconditions.requireNonNull(redis, "redis");
        this.keys = DomainPreconditions.requireNonNull(keys, "keys");
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
    }

    @Override
    public UUID store(UUID userId, String mimeType, String filename, byte[] bytes, Duration ttl) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonBlank(mimeType, "mimeType");
        if (bytes == null || bytes.length == 0 || bytes.length > MAX_BYTES) {
            throw new IllegalArgumentException("Ephemeral media bytes must be between 1 and " + MAX_BYTES);
        }
        Duration effectiveTtl = (ttl == null || ttl.isZero() || ttl.isNegative()) ? DEFAULT_TTL : ttl;
        UUID mediaId = UuidV7.next();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("mimeType", mimeType.trim());
        payload.put("filename", filename == null ? "" : filename.trim());
        payload.put("data", Base64.getEncoder().encodeToString(bytes));
        String key = keys.ephemeralMedia(userId, mediaId);
        redis.opsForValue().set(key, mapper.writeValueAsString(payload), effectiveTtl);
        return mediaId;
    }

    @Override
    public Optional<StoredMedia> load(UUID userId, UUID mediaId) {
        if (userId == null || mediaId == null) {
            return Optional.empty();
        }
        String key = keys.ephemeralMedia(userId, mediaId);
        String raw = redis.opsForValue().get(key);
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        try {
            JsonNode node = mapper.readTree(raw);
            String mimeType = node.path("mimeType").asString("");
            String filename = node.path("filename").asString("");
            String data = node.path("data").asString("");
            if (mimeType.isBlank() || data.isBlank()) {
                return Optional.empty();
            }
            byte[] bytes = Base64.getDecoder().decode(data);
            if (bytes.length == 0 || bytes.length > MAX_BYTES) {
                return Optional.empty();
            }
            return Optional.of(new StoredMedia(mediaId, mimeType, filename, bytes));
        } catch (RuntimeException ex) {
            log.warn("Failed to decode ephemeral media {}: {}", mediaId, ex.getMessage());
            return Optional.empty();
        }
    }
}
