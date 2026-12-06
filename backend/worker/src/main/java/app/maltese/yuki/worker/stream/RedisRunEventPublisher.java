package app.maltese.yuki.worker.stream;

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
 * Publishes per-run and user-global SSE events into short-lived Redis Streams
 * ({@code yuki:{env}:stream:run:{runId}} / {@code yuki:{env}:stream:user:{userId}})
 * and signals API nodes via the single node-level wakeup Pub/Sub channel.
 */
public final class RedisRunEventPublisher implements RunEventPublisher {

    public static final long RUN_STREAM_MAX_LEN = 2_000L;
    public static final long USER_STREAM_MAX_LEN = 500L;
    public static final Duration RUN_STREAM_TTL = Duration.ofMinutes(10);
    public static final Duration USER_STREAM_TTL = Duration.ofMinutes(5);

    private final StringRedisTemplate redis;
    private final RedisKeys keys;

    public RedisRunEventPublisher(StringRedisTemplate redis, RedisKeys keys) {
        this.redis = DomainPreconditions.requireNonNull(redis, "redis");
        this.keys = DomainPreconditions.requireNonNull(keys, "keys");
    }

    @Override
    public String publishRunEvent(UUID runId, RunEventType eventType, String dataJson) {
        DomainPreconditions.requireNonNull(runId, "runId");
        DomainPreconditions.requireNonNull(eventType, "eventType");
        String streamKey = keys.runStream(runId);
        String id = appendToStream(streamKey, eventType, dataJson, RUN_STREAM_MAX_LEN, RUN_STREAM_TTL);
        redis.convertAndSend(keys.runWakeupChannel(), runId.toString());
        return id;
    }

    @Override
    public String publishUserEvent(UUID userId, RunEventType eventType, String dataJson) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(eventType, "eventType");
        String streamKey = keys.userStream(userId);
        String id = appendToStream(streamKey, eventType, dataJson, USER_STREAM_MAX_LEN, USER_STREAM_TTL);
        redis.convertAndSend(keys.userWakeupChannel(), userId.toString());
        return id;
    }

    private String appendToStream(
            String streamKey, RunEventType eventType, String dataJson, long maxLen, Duration ttl) {
        Map<String, String> body = Map.of(
                "event", eventType.wireValue(),
                "data", dataJson == null ? "{}" : dataJson);
        RecordId recordId = redis.opsForStream().add(
                MapRecord.create(streamKey, body),
                RedisStreamCommands.XAddOptions.maxlen(maxLen).approximateTrimming(true));
        redis.expire(streamKey, ttl);
        return recordId == null ? "0-0" : recordId.getValue();
    }
}
