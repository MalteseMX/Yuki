package app.maltese.yuki.runtime.cache;

import app.maltese.yuki.domain.settings.SystemSettings;
import app.maltese.yuki.domain.settings.SystemSettingsRepository;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;

/**
 * Shared L1 Caffeine caching decorator around {@link SystemSettingsRepository} with Redis Pub/Sub invalidation.
 */
public final class CachedSystemSettingsRepository implements SystemSettingsRepository {

    private static final String KEY = "settings";
    private static final String RAW_KEY = "raw";

    private final SystemSettingsRepository delegate;
    private final CacheInvalidationPublisher invalidationPublisher;
    private final Cache<String, SystemSettings> cache;
    private final Cache<String, Map<String, String>> rawCache;

    public CachedSystemSettingsRepository(
            SystemSettingsRepository delegate,
            CacheInvalidationPublisher invalidationPublisher,
            Duration ttl) {
        this.delegate = DomainPreconditions.requireNonNull(delegate, "delegate");
        this.invalidationPublisher = invalidationPublisher;
        Duration effectiveTtl = ttl == null ? Duration.ofSeconds(60) : ttl;
        this.cache = Caffeine.newBuilder()
                .maximumSize(2)
                .expireAfterWrite(effectiveTtl)
                .build();
        this.rawCache = Caffeine.newBuilder()
                .maximumSize(2)
                .expireAfterWrite(effectiveTtl)
                .build();
    }

    public void invalidateLocal() {
        cache.invalidateAll();
        rawCache.invalidateAll();
    }

    @Override
    public Map<String, String> loadRaw() {
        Map<String, String> loaded = rawCache.get(RAW_KEY, k -> Map.copyOf(delegate.loadRaw()));
        return loaded == null ? Map.of() : loaded;
    }

    @Override
    public SystemSettings load() {
        SystemSettings loaded = cache.get(KEY, k -> delegate.load());
        return loaded == null ? SystemSettings.DEFAULTS : loaded;
    }

    @Override
    public SystemSettings upsert(Map<String, String> jsonValuesByKey, UUID updatedBy) {
        SystemSettings updated = delegate.upsert(jsonValuesByKey, updatedBy);
        cache.put(KEY, updated);
        rawCache.invalidateAll();
        if (invalidationPublisher != null) {
            invalidationPublisher.publish(CacheInvalidationPublisher.SCOPE_SYSTEM_SETTINGS);
        }
        return updated;
    }
}
