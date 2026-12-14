package app.maltese.yuki.worker.cache;

import app.maltese.yuki.domain.settings.SystemSettings;
import app.maltese.yuki.domain.settings.SystemSettingsRepository;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;

/**
 * Worker-side L1 Caffeine cache over {@link SystemSettingsRepository}, invalidated via Redis Pub/Sub.
 */
public final class WorkerCachedSystemSettingsRepository implements SystemSettingsRepository {

    private static final String KEY = "settings";

    private final SystemSettingsRepository delegate;
    private final Cache<String, SystemSettings> cache;

    public WorkerCachedSystemSettingsRepository(SystemSettingsRepository delegate, Duration ttl) {
        this.delegate = DomainPreconditions.requireNonNull(delegate, "delegate");
        this.cache = Caffeine.newBuilder()
                .maximumSize(2)
                .expireAfterWrite(ttl == null ? Duration.ofSeconds(60) : ttl)
                .build();
    }

    public void invalidateLocal() {
        cache.invalidateAll();
    }

    @Override
    public Map<String, String> loadRaw() {
        return delegate.loadRaw();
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
        return updated;
    }
}
