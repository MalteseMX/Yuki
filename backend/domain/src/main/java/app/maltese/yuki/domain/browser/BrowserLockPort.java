package app.maltese.yuki.domain.browser;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Per-assistant concurrency lock for sandbox lifecycle transitions (prevents duplicate E2B VMs)
 * and human takeover lock (prevents agent browser actions from stealing focus during user takeover).
 */
public interface BrowserLockPort {

    interface Lease extends AutoCloseable {
        @Override
        void close();
    }

    Lease acquireLifecycleLock(UUID assistantId, Duration waitTimeout, Duration leaseTtl);

    boolean isTakeoverLocked(UUID assistantId);

    void setTakeoverLock(UUID assistantId, UUID takeoverId, Duration ttl);

    void clearTakeoverLock(UUID assistantId);

    static BrowserLockPort inMemory() {
        return new InMemoryBrowserLockPort();
    }

    final class InMemoryBrowserLockPort implements BrowserLockPort {
        private final ConcurrentHashMap<UUID, ReentrantLock> lifecycleLocks = new ConcurrentHashMap<>();
        private final ConcurrentHashMap<UUID, Instant> takeoverLocks = new ConcurrentHashMap<>();

        @Override
        public Lease acquireLifecycleLock(UUID assistantId, Duration waitTimeout, Duration leaseTtl) {
            ReentrantLock lock = lifecycleLocks.computeIfAbsent(assistantId, k -> new ReentrantLock());
            lock.lock();
            return lock::unlock;
        }

        @Override
        public boolean isTakeoverLocked(UUID assistantId) {
            Instant exp = takeoverLocks.get(assistantId);
            if (exp == null) {
                return false;
            }
            if (!exp.isAfter(Instant.now())) {
                takeoverLocks.remove(assistantId, exp);
                return false;
            }
            return true;
        }

        @Override
        public void setTakeoverLock(UUID assistantId, UUID takeoverId, Duration ttl) {
            Duration safe = (ttl == null || ttl.isZero() || ttl.isNegative()) ? Duration.ofMinutes(10) : ttl;
            takeoverLocks.put(assistantId, Instant.now().plus(safe));
        }

        @Override
        public void clearTakeoverLock(UUID assistantId) {
            takeoverLocks.remove(assistantId);
        }
    }
}
