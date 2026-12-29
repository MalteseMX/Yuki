package app.maltese.yuki.runtime.stream;

import app.maltese.yuki.common.redis.RedisKeys;
import app.maltese.yuki.domain.agent.RunCancellationPort;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.util.UUID;

/**
 * Shared Redis-backed run cancellation flag allowing prompt abortion during active LLM streaming steps.
 */
public final class RedisRunCancellationPort implements RunCancellationPort {

    private static final Duration FLAG_TTL = Duration.ofMinutes(30);

    private final StringRedisTemplate redis;
    private final RedisKeys keys;

    public RedisRunCancellationPort(StringRedisTemplate redis, RedisKeys keys) {
        this.redis = DomainPreconditions.requireNonNull(redis, "redis");
        this.keys = DomainPreconditions.requireNonNull(keys, "keys");
    }

    @Override
    public void requestCancel(UUID runId) {
        DomainPreconditions.requireNonNull(runId, "runId");
        redis.opsForValue().set(keys.runCancelFlag(runId), "1", FLAG_TTL);
    }

    @Override
    public boolean isCancelled(UUID runId) {
        if (runId == null) {
            return false;
        }
        return Boolean.TRUE.equals(redis.hasKey(keys.runCancelFlag(runId)));
    }

    @Override
    public void clear(UUID runId) {
        if (runId == null) {
            return;
        }
        redis.delete(keys.runCancelFlag(runId));
    }
}
