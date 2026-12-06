package app.maltese.yuki.api.stream;

import app.maltese.yuki.domain.shared.DomainPreconditions;
import org.springframework.data.domain.Range;
import org.springframework.data.redis.connection.Limit;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Reads ordered frames from a Redis Stream with exact {@code Last-Event-ID} exclusive cursoring.
 */
public final class RedisStreamReader {

    private static final int BATCH_SIZE = 100;

    private final StringRedisTemplate redis;

    public RedisStreamReader(StringRedisTemplate redis) {
        this.redis = DomainPreconditions.requireNonNull(redis, "redis");
    }

    public List<StreamFrame> readAfter(String streamKey, String lastEventId) {
        DomainPreconditions.requireNonBlank(streamKey, "streamKey");
        Range<String> range = (lastEventId == null || lastEventId.isBlank() || "0-0".equals(lastEventId))
                ? Range.unbounded()
                : Range.rightUnbounded(Range.Bound.exclusive(lastEventId.trim()));

        List<MapRecord<String, Object, Object>> records = redis.opsForStream()
                .range(streamKey, range, Limit.limit().count(BATCH_SIZE));
        if (records == null || records.isEmpty()) {
            return List.of();
        }
        List<StreamFrame> frames = new ArrayList<>(records.size());
        for (MapRecord<String, Object, Object> rec : records) {
            Map<Object, Object> map = rec.getValue();
            String event = String.valueOf(map.getOrDefault("event", "message"));
            String data = String.valueOf(map.getOrDefault("data", "{}"));
            frames.add(new StreamFrame(rec.getId().getValue(), event, data));
        }
        return frames;
    }
}
