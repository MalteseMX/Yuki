package app.maltese.yuki.runtime.cache;

import app.maltese.yuki.domain.catalog.ModelCatalogRepository;
import app.maltese.yuki.domain.catalog.ModelPrice;
import app.maltese.yuki.domain.catalog.ModelProvider;
import app.maltese.yuki.domain.catalog.NewModelPrice;
import app.maltese.yuki.domain.catalog.NewModelProvider;
import app.maltese.yuki.domain.catalog.NewProviderModel;
import app.maltese.yuki.domain.catalog.ProviderModel;
import app.maltese.yuki.domain.catalog.ProviderModelUpdate;
import app.maltese.yuki.domain.catalog.ProviderUpdate;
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
 * Shared L1 Caffeine caching decorator around {@link ModelCatalogRepository} paired with
 * cluster-wide Redis Pub/Sub invalidation.
 */
public final class CachedModelCatalogRepository implements ModelCatalogRepository {

    private static final String ENABLED_PROVIDERS_KEY = "enabled:llm";

    private final ModelCatalogRepository delegate;
    private final CacheInvalidationPublisher invalidationPublisher;
    private final Cache<String, List<ModelProvider>> enabledProvidersCache;
    private final Cache<String, Optional<ModelPrice>> activePriceCache;

    public CachedModelCatalogRepository(
            ModelCatalogRepository delegate,
            CacheInvalidationPublisher invalidationPublisher,
            Duration providerTtl,
            Duration priceTtl) {
        this.delegate = DomainPreconditions.requireNonNull(delegate, "delegate");
        this.invalidationPublisher = invalidationPublisher;
        this.enabledProvidersCache = Caffeine.newBuilder()
                .maximumSize(16)
                .expireAfterWrite(providerTtl == null ? Duration.ofSeconds(60) : providerTtl)
                .recordStats()
                .build();
        this.activePriceCache = Caffeine.newBuilder()
                .maximumSize(500)
                .expireAfterWrite(priceTtl == null ? Duration.ofMinutes(5) : priceTtl)
                .recordStats()
                .build();
    }

    public void bindMetrics(MeterRegistry registry) {
        if (registry == null) {
            return;
        }
        CaffeineCacheMetrics.monitor(registry, enabledProvidersCache, "yuki_model_providers");
        CaffeineCacheMetrics.monitor(registry, activePriceCache, "yuki_model_prices");
    }

    public void invalidateLocal() {
        enabledProvidersCache.invalidateAll();
        activePriceCache.invalidateAll();
    }

    @Override
    public ModelProvider createProvider(NewModelProvider provider) {
        ModelProvider created = delegate.createProvider(provider);
        invalidateAndBroadcast();
        return created;
    }

    @Override
    public Optional<ModelProvider> findProviderById(UUID id) {
        return delegate.findProviderById(id);
    }

    @Override
    public List<ModelProvider> listEnabledProviders() {
        List<ModelProvider> cached = enabledProvidersCache.get(
                ENABLED_PROVIDERS_KEY, k -> List.copyOf(delegate.listEnabledProviders()));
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
        List<ModelProvider> cached = enabledProvidersCache.get(
                "enabled:" + cat, k -> List.copyOf(delegate.listEnabledProvidersByCategory(cat)));
        return cached == null ? List.of() : cached;
    }

    @Override
    public ModelProvider updateProviderEnabled(UUID id, boolean enabled) {
        ModelProvider updated = delegate.updateProviderEnabled(id, enabled);
        invalidateAndBroadcast();
        return updated;
    }

    @Override
    public Optional<ModelProvider> updateProvider(UUID id, ProviderUpdate update) {
        Optional<ModelProvider> updated = delegate.updateProvider(id, update);
        if (updated.isPresent()) {
            invalidateAndBroadcast();
        }
        return updated;
    }

    @Override
    public boolean deleteProvider(UUID id) {
        boolean deleted = delegate.deleteProvider(id);
        if (deleted) {
            invalidateAndBroadcast();
        }
        return deleted;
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
    public ProviderModel createModel(NewProviderModel model) {
        ProviderModel created = delegate.createModel(model);
        invalidateAndBroadcast();
        return created;
    }

    @Override
    public Optional<ProviderModel> updateModel(UUID id, ProviderModelUpdate update) {
        Optional<ProviderModel> updated = delegate.updateModel(id, update);
        if (updated.isPresent()) {
            invalidateAndBroadcast();
        }
        return updated;
    }

    @Override
    public boolean deleteModel(UUID id) {
        boolean deleted = delegate.deleteModel(id);
        if (deleted) {
            invalidateAndBroadcast();
        }
        return deleted;
    }

    @Override
    public ModelPrice createPrice(NewModelPrice price) {
        ModelPrice created = delegate.createPrice(price);
        invalidateAndBroadcast();
        return created;
    }

    @Override
    public List<ModelPrice> listPrices(String modelName, int limit) {
        return delegate.listPrices(modelName, limit);
    }

    @Override
    public Optional<ModelPrice> findActivePrice(String modelName, Instant asOf) {
        if (modelName == null || modelName.isBlank()) {
            return Optional.empty();
        }
        if (asOf != null && Math.abs(Duration.between(asOf, Instant.now()).toSeconds()) > 10) {
            return delegate.findActivePrice(modelName, asOf);
        }
        Optional<ModelPrice> cached = activePriceCache.get(
                modelName.trim(),
                k -> delegate.findActivePrice(k, asOf == null ? Instant.now() : asOf));
        return cached == null ? Optional.empty() : cached;
    }

    private void invalidateAndBroadcast() {
        invalidateLocal();
        if (invalidationPublisher != null) {
            invalidationPublisher.publish(CacheInvalidationPublisher.SCOPE_MODEL_CATALOG);
        }
    }
}
