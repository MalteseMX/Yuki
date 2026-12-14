package app.maltese.yuki.worker.cache;

import app.maltese.yuki.domain.catalog.ModelCatalogRepository;
import app.maltese.yuki.domain.catalog.ModelPrice;
import app.maltese.yuki.domain.catalog.ModelProvider;
import app.maltese.yuki.domain.catalog.NewModelPrice;
import app.maltese.yuki.domain.catalog.NewModelProvider;
import app.maltese.yuki.domain.catalog.ProviderModel;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.cache.CaffeineCacheMetrics;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Worker-side L1 Caffeine cache over {@link ModelCatalogRepository}, invalidated in real time
 * via Redis Pub/Sub channel {@code yuki:{env}:cache:invalidate}.
 */
public final class WorkerCachedModelCatalogRepository implements ModelCatalogRepository {

    private static final String ENABLED_KEY = "enabled:llm";

    private final ModelCatalogRepository delegate;
    private final Cache<String, List<ModelProvider>> providersCache;
    private final Cache<String, Optional<ModelPrice>> priceCache;

    public WorkerCachedModelCatalogRepository(
            ModelCatalogRepository delegate,
            Duration providerTtl,
            Duration priceTtl) {
        this.delegate = DomainPreconditions.requireNonNull(delegate, "delegate");
        this.providersCache = Caffeine.newBuilder()
                .maximumSize(16)
                .expireAfterWrite(providerTtl == null ? Duration.ofSeconds(60) : providerTtl)
                .recordStats()
                .build();
        this.priceCache = Caffeine.newBuilder()
                .maximumSize(500)
                .expireAfterWrite(priceTtl == null ? Duration.ofMinutes(5) : priceTtl)
                .recordStats()
                .build();
    }

    public void bindMetrics(MeterRegistry registry) {
        if (registry == null) {
            return;
        }
        CaffeineCacheMetrics.monitor(registry, providersCache, "yuki_worker_model_providers");
        CaffeineCacheMetrics.monitor(registry, priceCache, "yuki_worker_model_prices");
    }

    public void invalidateLocal() {
        providersCache.invalidateAll();
        priceCache.invalidateAll();
    }

    @Override
    public ModelProvider createProvider(NewModelProvider provider) {
        ModelProvider created = delegate.createProvider(provider);
        invalidateLocal();
        return created;
    }

    @Override
    public Optional<ModelProvider> findProviderById(UUID id) {
        return delegate.findProviderById(id);
    }

    @Override
    public List<ModelProvider> listEnabledProviders() {
        List<ModelProvider> cached = providersCache.get(ENABLED_KEY, k -> List.copyOf(delegate.listEnabledProviders()));
        return cached == null ? List.of() : cached;
    }

    @Override
    public List<ModelProvider> listAllProviders() {
        return delegate.listAllProviders();
    }

    @Override
    public List<ModelProvider> listAllProvidersByCategory(String category) {
        return delegate.listAllProvidersByCategory(category);
    }

    @Override
    public List<ModelProvider> listEnabledProvidersByCategory(String category) {
        String cat = (category == null || category.isBlank()) ? "llm" : category.trim();
        List<ModelProvider> cached = providersCache.get(
                "enabled:" + cat, k -> List.copyOf(delegate.listEnabledProvidersByCategory(cat)));
        return cached == null ? List.of() : cached;
    }

    @Override
    public List<ProviderModel> listModels(UUID providerId, String modelType, Boolean enabledOnly) {
        return delegate.listModels(providerId, modelType, enabledOnly);
    }

    @Override
    public Optional<ProviderModel> findModelById(UUID id) {
        return delegate.findModelById(id);
    }

    @Override
    public ModelProvider updateProviderEnabled(UUID id, boolean enabled) {
        ModelProvider updated = delegate.updateProviderEnabled(id, enabled);
        invalidateLocal();
        return updated;
    }

    @Override
    public ModelPrice createPrice(NewModelPrice price) {
        ModelPrice created = delegate.createPrice(price);
        invalidateLocal();
        return created;
    }

    @Override
    public Optional<ModelPrice> findActivePrice(String modelName, Instant asOf) {
        if (modelName == null || modelName.isBlank()) {
            return Optional.empty();
        }
        if (asOf != null && Math.abs(Duration.between(asOf, Instant.now()).toSeconds()) > 10) {
            return delegate.findActivePrice(modelName, asOf);
        }
        Optional<ModelPrice> cached = priceCache.get(
                modelName.trim(),
                k -> delegate.findActivePrice(k, asOf == null ? Instant.now() : asOf));
        return cached == null ? Optional.empty() : cached;
    }
}
