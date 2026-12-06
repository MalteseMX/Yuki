package app.maltese.yuki.persistence;

import app.maltese.yuki.domain.catalog.ModelCatalogRepository;
import app.maltese.yuki.domain.catalog.ModelPrice;
import app.maltese.yuki.domain.catalog.ModelProvider;
import app.maltese.yuki.domain.catalog.NewModelPrice;
import app.maltese.yuki.domain.catalog.NewModelProvider;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.persistence.jooq.tables.records.ModelPricesRecord;
import app.maltese.yuki.persistence.jooq.tables.records.ModelProvidersRecord;
import org.jooq.DSLContext;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static app.maltese.yuki.persistence.jooq.tables.ModelPrices.MODEL_PRICES;
import static app.maltese.yuki.persistence.jooq.tables.ModelProviders.MODEL_PROVIDERS;

public final class JooqModelCatalogRepository implements ModelCatalogRepository {

    private final DSLContext dsl;

    public JooqModelCatalogRepository(DSLContext dsl) {
        this.dsl = DomainPreconditions.requireNonNull(dsl, "dsl");
    }

    @Override
    public ModelProvider createProvider(NewModelProvider provider) {
        DomainPreconditions.requireNonNull(provider, "provider");
        ModelProvidersRecord record = dsl.insertInto(MODEL_PROVIDERS)
                .set(MODEL_PROVIDERS.NAME, provider.name().trim())
                .set(MODEL_PROVIDERS.PROTOCOL, provider.protocol())
                .set(MODEL_PROVIDERS.BASE_URL, provider.baseUrl().trim())
                .set(MODEL_PROVIDERS.API_KEY_ENC, provider.apiKeyEnc())
                .set(MODEL_PROVIDERS.KEY_VERSION, provider.keyVersion())
                .set(MODEL_PROVIDERS.WEIGHT, provider.weight())
                .set(MODEL_PROVIDERS.PRIORITY, provider.priority())
                .set(MODEL_PROVIDERS.ENABLED, provider.enabled())
                .set(MODEL_PROVIDERS.RPM_LIMIT, provider.rpmLimit())
                .set(MODEL_PROVIDERS.TPM_LIMIT, provider.tpmLimit())
                .returning()
                .fetchSingle();
        return mapProvider(record);
    }

    @Override
    public Optional<ModelProvider> findProviderById(UUID id) {
        DomainPreconditions.requireNonNull(id, "id");
        return dsl.selectFrom(MODEL_PROVIDERS)
                .where(MODEL_PROVIDERS.ID.eq(id))
                .fetchOptional(JooqModelCatalogRepository::mapProvider);
    }

    @Override
    public List<ModelProvider> listEnabledProviders() {
        return dsl.selectFrom(MODEL_PROVIDERS)
                .where(MODEL_PROVIDERS.ENABLED.isTrue())
                .orderBy(MODEL_PROVIDERS.PRIORITY.asc(), MODEL_PROVIDERS.WEIGHT.desc(), MODEL_PROVIDERS.NAME.asc())
                .fetch(JooqModelCatalogRepository::mapProvider);
    }

    @Override
    public List<ModelProvider> listAllProviders() {
        return dsl.selectFrom(MODEL_PROVIDERS)
                .orderBy(MODEL_PROVIDERS.PRIORITY.asc(), MODEL_PROVIDERS.NAME.asc())
                .fetch(JooqModelCatalogRepository::mapProvider);
    }

    @Override
    public ModelProvider updateProviderEnabled(UUID id, boolean enabled) {
        DomainPreconditions.requireNonNull(id, "id");
        return dsl.update(MODEL_PROVIDERS)
                .set(MODEL_PROVIDERS.ENABLED, enabled)
                .set(MODEL_PROVIDERS.UPDATED_AT, OffsetDateTime.now(ZoneOffset.UTC))
                .where(MODEL_PROVIDERS.ID.eq(id))
                .returning()
                .fetchOptional(JooqModelCatalogRepository::mapProvider)
                .orElseThrow(() -> new IllegalStateException("provider not found: " + id));
    }

    @Override
    public ModelPrice createPrice(NewModelPrice price) {
        DomainPreconditions.requireNonNull(price, "price");
        ModelPricesRecord record = dsl.insertInto(MODEL_PRICES)
                .set(MODEL_PRICES.MODEL_NAME, price.modelName().trim())
                .set(MODEL_PRICES.INPUT_MICROS_PER_1M, price.inputMicrosPer1M())
                .set(MODEL_PRICES.CACHED_INPUT_MICROS_PER_1M, price.cachedInputMicrosPer1M())
                .set(MODEL_PRICES.OUTPUT_MICROS_PER_1M, price.outputMicrosPer1M())
                .set(MODEL_PRICES.EFFECTIVE_FROM, JooqSupport.toOffsetDateTime(price.effectiveFrom()))
                .returning()
                .fetchSingle();
        return mapPrice(record);
    }

    @Override
    public Optional<ModelPrice> findActivePrice(String modelName, Instant asOf) {
        DomainPreconditions.requireNonBlank(modelName, "modelName");
        Instant ts = asOf == null ? Instant.now() : asOf;
        return dsl.selectFrom(MODEL_PRICES)
                .where(MODEL_PRICES.MODEL_NAME.eq(modelName.trim())
                        .and(MODEL_PRICES.EFFECTIVE_FROM.le(JooqSupport.toOffsetDateTime(ts))))
                .orderBy(MODEL_PRICES.EFFECTIVE_FROM.desc(), MODEL_PRICES.CREATED_AT.desc())
                .limit(1)
                .fetchOptional(JooqModelCatalogRepository::mapPrice);
    }

    private static ModelProvider mapProvider(ModelProvidersRecord r) {
        return new ModelProvider(
                r.getId(),
                r.getName(),
                r.getProtocol(),
                r.getBaseUrl(),
                r.getApiKeyEnc(),
                r.getKeyVersion(),
                r.getWeight(),
                r.getPriority(),
                Boolean.TRUE.equals(r.getEnabled()),
                r.getRpmLimit(),
                r.getTpmLimit(),
                JooqSupport.toInstant(r.getCreatedAt()),
                JooqSupport.toInstant(r.getUpdatedAt()));
    }

    private static ModelPrice mapPrice(ModelPricesRecord r) {
        return new ModelPrice(
                r.getId(),
                r.getModelName(),
                r.getInputMicrosPer_1m(),
                r.getCachedInputMicrosPer_1m(),
                r.getOutputMicrosPer_1m(),
                JooqSupport.toInstant(r.getEffectiveFrom()),
                JooqSupport.toInstant(r.getCreatedAt()));
    }
}
