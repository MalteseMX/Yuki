package app.maltese.yuki.api.stream;

import app.maltese.yuki.common.redis.RedisKeys;
import app.maltese.yuki.domain.agent.RunEventPublisher;
import app.maltese.yuki.domain.agent.RunEventType;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import org.springframework.data.redis.connection.RedisStreamCommands;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;

/**
 * Publishes user-global notifications (such as {@code workspace.tree.changed}) from {@code api}
 * into Redis Streams and wakes up subscribed API nodes via the single node-level wakeup channel.
 */
public final class ApiRunEventPublisher implements RunEventPublisher {

    private static final long RUN_STREAM_MAX_LEN = 2_000L;
    private static final long USER_STREAM_MAX_LEN = 500L;
    private static final Duration RUN_STREAM_TTL = Duration.ofMinutes(10);
    private static final Duration USER_STREAM_TTL = Duration.ofMinutes(5);

    private final StringRedisTemplate redis;
    private final RedisKeys keys;

    public ApiRunEventPublisher(StringRedisTemplate redis, RedisKeys keys) {
        this.redis = DomainPreconditions.requireNonNull(redis, "redis");
        this.keys = DomainPreconditions.requireNonNull(keys, "keys");
    }

    @Override
    public String publishRunEvent(UUID runId, RunEventType eventType, String dataJson) {
        String key = keys.runStream(runId);
        String id = append(key, eventType, dataJson, RUN_STREAM_MAX_LEN, RUN_STREAM_TTL);
        redis.convertAndSend(keys.runWakeupChannel(), runId.toString());
        return id;
    }

    @Override
    public String publishUserEvent(UUID userId, RunEventType eventType, String dataJson) {
        String key = keys.userStream(userId);
        String id = append(key, eventType, dataJson, USER_STREAM_MAX_LEN, USER_STREAM_TTL);
        redis.convertAndSend(keys.userWakeupChannel(), userId.toString());
        return id;
    }

    private String append(String streamKey, RunEventType type, String dataJson, long maxLen, Duration ttl) {
        RecordId recordId = redis.opsForStream().add(
                MapRecord.create(streamKey, Map.of(
                        "event", type.wireValue(),
                        "data", dataJson == null ? "{}" : dataJson)),
                RedisStreamCommands.XAddOptions.maxlen(maxLen).approximateTrimming(true));
        redis.expire(streamKey, ttl);
        return recordId == null ? "0-0" : recordId.getValue();
    }
}
