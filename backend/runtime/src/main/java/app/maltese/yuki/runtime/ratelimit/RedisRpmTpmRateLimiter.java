package app.maltese.yuki.runtime.ratelimit;

import app.maltese.yuki.common.redis.RedisKeys;
import app.maltese.yuki.domain.llm.RateLimitPort;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

import java.util.List;

/**
 * Atomic Redis Lua dual-dimension RPM + TPM distributed rate limiter with post-call TPM reconciliation.
 * Shared across both {@code api} and {@code worker} runtimes.
 */
public final class RedisRpmTpmRateLimiter implements RateLimitPort {

    private static final long WINDOW_MS = 60_000L;

    static final String ACQUIRE_LUA = """
            local rpmKey = KEYS[1]
            local tpmKey = KEYS[2]
            local rpmLimit = tonumber(ARGV[1])
            local tpmLimit = tonumber(ARGV[2])
            local estTokens = tonumber(ARGV[3])
            local windowMs = tonumber(ARGV[4])

            local curRpm = tonumber(redis.call('GET', rpmKey) or '0')
            local curTpm = tonumber(redis.call('GET', tpmKey) or '0')

            if rpmLimit > 0 and (curRpm + 1) > rpmLimit then
                local ttl = redis.call('PTTL', rpmKey)
                if ttl < 0 then ttl = windowMs end
                return {0, math.max(0, rpmLimit - curRpm), math.max(0, tpmLimit - curTpm), ttl}
            end
            if tpmLimit > 0 and (curTpm + estTokens) > tpmLimit then
                local ttl = redis.call('PTTL', tpmKey)
                if ttl < 0 then ttl = windowMs end
                return {0, math.max(0, rpmLimit - curRpm), math.max(0, tpmLimit - curTpm), ttl}
            end

            local nextRpm = curRpm
            if rpmLimit > 0 then
                nextRpm = redis.call('INCR', rpmKey)
                if nextRpm == 1 then redis.call('PEXPIRE', rpmKey, windowMs) end
            end
            local nextTpm = curTpm
            if tpmLimit > 0 and estTokens > 0 then
                nextTpm = redis.call('INCRBY', tpmKey, estTokens)
                if curTpm == 0 then redis.call('PEXPIRE', tpmKey, windowMs) end
            end
            return {1, math.max(0, rpmLimit - nextRpm), math.max(0, tpmLimit - nextTpm), 0}
            """;

    static final String RECONCILE_LUA = """
            local tpmKey = KEYS[1]
            local delta = tonumber(ARGV[1])
            if redis.call('EXISTS', tpmKey) == 0 then
                return 0
            end
            local nextVal = redis.call('INCRBY', tpmKey, delta)
            if nextVal < 0 then
                redis.call('SET', tpmKey, '0', 'KEEPTTL')
                return 0
            end
            return nextVal
            """;

    private static final DefaultRedisScript<List> ACQUIRE_SCRIPT = new DefaultRedisScript<>(ACQUIRE_LUA, List.class);
    private static final DefaultRedisScript<Long> RECONCILE_SCRIPT = new DefaultRedisScript<>(RECONCILE_LUA, Long.class);

    private final StringRedisTemplate redis;
    private final RedisKeys keys;

    public RedisRpmTpmRateLimiter(StringRedisTemplate redis, RedisKeys keys) {
        this.redis = DomainPreconditions.requireNonNull(redis, "redis");
        this.keys = DomainPreconditions.requireNonNull(keys, "keys");
    }

    @Override
    @SuppressWarnings("unchecked")
    public LimitDecision tryAcquire(String scope, String id, int rpmLimit, long tpmLimit, long estimatedTokens) {
        if (rpmLimit <= 0 && tpmLimit <= 0) {
            return new LimitDecision(true, Long.MAX_VALUE, Long.MAX_VALUE, 0L);
        }
        String rpmKey = keys.rpmRateLimit(scope, id);
        String tpmKey = keys.tpmRateLimit(scope, id);
        List<Object> res = redis.execute(
                ACQUIRE_SCRIPT,
                List.of(rpmKey, tpmKey),
                String.valueOf(Math.max(0, rpmLimit)),
                String.valueOf(Math.max(0L, tpmLimit)),
                String.valueOf(Math.max(0L, estimatedTokens)),
                String.valueOf(WINDOW_MS));
        if (res == null || res.size() < 4) {
            return new LimitDecision(true, Math.max(0, rpmLimit), Math.max(0L, tpmLimit), 0L);
        }
        boolean allowed = toLong(res.get(0)) == 1L;
        return new LimitDecision(allowed, toLong(res.get(1)), toLong(res.get(2)), toLong(res.get(3)));
    }

    @Override
    public void reconcileTokens(String scope, String id, long tokenDelta) {
        if (tokenDelta == 0L) {
            return;
        }
        String tpmKey = keys.tpmRateLimit(scope, id);
        redis.execute(RECONCILE_SCRIPT, List.of(tpmKey), String.valueOf(tokenDelta));
    }

    private static long toLong(Object val) {
        if (val instanceof Number n) {
            return n.longValue();
        }
        return Long.parseLong(String.valueOf(val));
    }
}
