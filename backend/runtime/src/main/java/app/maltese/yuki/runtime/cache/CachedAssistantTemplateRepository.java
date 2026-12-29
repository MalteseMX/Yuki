package app.maltese.yuki.runtime.cache;

import app.maltese.yuki.domain.assistant.AssistantTemplate;
import app.maltese.yuki.domain.assistant.AssistantTemplateRepository;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.cache.CaffeineCacheMetrics;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Shared L1 Caffeine caching decorator around {@link AssistantTemplateRepository} with Redis Pub/Sub invalidation.
 */
public final class CachedAssistantTemplateRepository implements AssistantTemplateRepository {

    private static final String ENABLED_KEY = "enabled";

    private final AssistantTemplateRepository delegate;
    private final Cache<String, List<AssistantTemplate>> enabledCache;
    private final Cache<UUID, Optional<AssistantTemplate>> byIdCache;

    public CachedAssistantTemplateRepository(AssistantTemplateRepository delegate, Duration ttl) {
        this.delegate = DomainPreconditions.requireNonNull(delegate, "delegate");
        Duration effectiveTtl = ttl == null ? Duration.ofMinutes(5) : ttl;
        this.enabledCache = Caffeine.newBuilder()
                .maximumSize(4)
                .expireAfterWrite(effectiveTtl)
                .recordStats()
                .build();
        this.byIdCache = Caffeine.newBuilder()
                .maximumSize(200)
                .expireAfterWrite(effectiveTtl)
                .recordStats()
                .build();
    }

    public void bindMetrics(MeterRegistry registry) {
        if (registry == null) {
            return;
        }
        CaffeineCacheMetrics.monitor(registry, enabledCache, "yuki_assistant_templates");
        CaffeineCacheMetrics.monitor(registry, byIdCache, "yuki_assistant_template_by_id");
    }

    public void invalidateLocal() {
        enabledCache.invalidateAll();
        byIdCache.invalidateAll();
    }

    @Override
    public List<AssistantTemplate> listEnabled() {
        List<AssistantTemplate> cached = enabledCache.get(ENABLED_KEY, k -> List.copyOf(delegate.listEnabled()));
        return cached == null ? List.of() : cached;
    }

    @Override
    public Optional<AssistantTemplate> findById(UUID templateId) {
        if (templateId == null) {
            return Optional.empty();
        }
        Optional<AssistantTemplate> cached = byIdCache.get(templateId, delegate::findById);
        return cached == null ? Optional.empty() : cached;
    }
}
