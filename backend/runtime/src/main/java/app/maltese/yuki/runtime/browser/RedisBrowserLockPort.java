package app.maltese.yuki.runtime.browser;

import app.maltese.yuki.common.redis.RedisKeys;
import app.maltese.yuki.domain.browser.BrowserLockPort;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

/**
 * Redis-backed distributed per-assistant lifecycle lock and takeover lock.
 */
public final class RedisBrowserLockPort implements BrowserLockPort {

    private static final Logger log = LoggerFactory.getLogger(RedisBrowserLockPort.class);

    private static final DefaultRedisScript<Long> UNLOCK_SCRIPT = new DefaultRedisScript<>(
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end",
            Long.class);

    private final StringRedisTemplate redis;
    private final RedisKeys keys;

    public RedisBrowserLockPort(StringRedisTemplate redis, RedisKeys keys) {
        this.redis = DomainPreconditions.requireNonNull(redis, "redis");
        this.keys = DomainPreconditions.requireNonNull(keys, "keys");
    }

    @Override
    public Lease acquireLifecycleLock(UUID assistantId, Duration waitTimeout, Duration leaseTtl) {
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        Duration effectiveWait = (waitTimeout == null || waitTimeout.isNegative()) ? Duration.ofSeconds(15) : waitTimeout;
        Duration effectiveLease = (leaseTtl == null || leaseTtl.isZero() || leaseTtl.isNegative())
                ? Duration.ofSeconds(90)
                : leaseTtl;
        String key = keys.browserLock(assistantId);
        String owner = UUID.randomUUID().toString();
        long deadlineNanos = System.nanoTime() + effectiveWait.toNanos();

        while (true) {
            Boolean acquired = redis.opsForValue().setIfAbsent(key, owner, effectiveLease);
            if (Boolean.TRUE.equals(acquired)) {
                return () -> {
                    try {
                        redis.execute(UNLOCK_SCRIPT, List.of(key), owner);
                    } catch (RuntimeException ex) {
                        log.debug("Failed to release browser lifecycle lock for {}: {}", assistantId, ex.getMessage());
                    }
                };
            }
            if (System.nanoTime() >= deadlineNanos) {
                throw new IllegalStateException("Browser sandbox is busy for assistant " + assistantId + "; retry shortly");
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted waiting for browser lifecycle lock", ex);
            }
        }
    }

    @Override
    public boolean isTakeoverLocked(UUID assistantId) {
        if (assistantId == null) {
            return false;
        }
        String val = redis.opsForValue().get(keys.browserTakeoverLock(assistantId));
        return val != null && !val.isBlank();
    }

    @Override
    public void setTakeoverLock(UUID assistantId, UUID takeoverId, Duration ttl) {
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        Duration safe = (ttl == null || ttl.isZero() || ttl.isNegative()) ? Duration.ofMinutes(10) : ttl;
        String value = takeoverId == null ? "locked" : takeoverId.toString();
        redis.opsForValue().set(keys.browserTakeoverLock(assistantId), value, safe);
    }

    @Override
    public void clearTakeoverLock(UUID assistantId) {
        if (assistantId == null) {
            return;
        }
        redis.delete(keys.browserTakeoverLock(assistantId));
    }
}
