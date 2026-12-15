package app.maltese.yuki.persistence;

import app.maltese.yuki.common.id.UuidV7;
import app.maltese.yuki.domain.catalog.ModelCatalogRepository;
import app.maltese.yuki.domain.catalog.ModelPrice;
import app.maltese.yuki.domain.catalog.ModelProvider;
import app.maltese.yuki.domain.catalog.NewModelPrice;
import app.maltese.yuki.domain.catalog.NewModelProvider;
import app.maltese.yuki.domain.catalog.NewProviderModel;
import app.maltese.yuki.domain.catalog.ProviderModel;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.JsonObject;
import app.maltese.yuki.persistence.jooq.tables.records.ModelPricesRecord;
import app.maltese.yuki.persistence.jooq.tables.records.ModelProvidersRecord;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.JSONB;
import org.jooq.Record;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static app.maltese.yuki.persistence.jooq.tables.ModelPrices.MODEL_PRICES;
import static app.maltese.yuki.persistence.jooq.tables.ModelProviders.MODEL_PROVIDERS;
import static app.maltese.yuki.persistence.jooq.tables.ProviderModels.PROVIDER_MODELS;

public final class JooqModelCatalogRepository implements ModelCatalogRepository {

    private final DSLContext dsl;

    public JooqModelCatalogRepository(DSLContext dsl) {
        this.dsl = DomainPreconditions.requireNonNull(dsl, "dsl");
    }

    @Override
    public ModelProvider createProvider(NewModelProvider provider) {
        DomainPreconditions.requireNonNull(provider, "provider");
        return dsl.transactionResult(cfg -> {
            DSLContext tx = cfg.dsl();
            if (provider.isDefault()) {
                tx.update(MODEL_PROVIDERS)
                        .set(MODEL_PROVIDERS.IS_DEFAULT, false)
                        .set(MODEL_PROVIDERS.UPDATED_AT, OffsetDateTime.now(ZoneOffset.UTC))
                        .where(MODEL_PROVIDERS.CATEGORY.eq(provider.category())
                                .and(MODEL_PROVIDERS.IS_DEFAULT.isTrue()))
                        .execute();
            }
            ModelProvidersRecord record = tx.insertInto(MODEL_PROVIDERS)
                    .set(MODEL_PROVIDERS.ID, UuidV7.next())
                    .set(MODEL_PROVIDERS.NAME, provider.name().trim())
                    .set(MODEL_PROVIDERS.CATEGORY, provider.category())
                    .set(MODEL_PROVIDERS.PROTOCOL, provider.protocol())
                    .set(MODEL_PROVIDERS.BASE_URL, provider.baseUrl().trim())
                    .set(MODEL_PROVIDERS.API_KEY_ENC, provider.apiKeyEnc())
                    .set(MODEL_PROVIDERS.API_KEY_HINT, provider.apiKeyHint())
                    .set(MODEL_PROVIDERS.KEY_VERSION, provider.keyVersion())
                    .set(MODEL_PROVIDERS.WEIGHT, provider.weight())
                    .set(MODEL_PROVIDERS.PRIORITY, provider.priority())
                    .set(MODEL_PROVIDERS.ENABLED, provider.enabled())
                    .set(MODEL_PROVIDERS.RPM_LIMIT, provider.rpmLimit())
                    .set(MODEL_PROVIDERS.TPM_LIMIT, provider.tpmLimit())
                    .set(MODEL_PROVIDERS.EXTRA_CONFIG, JSONB.jsonb(provider.extraConfig().raw()))
                    .set(MODEL_PROVIDERS.IS_DEFAULT, provider.isDefault())
                    .returning()
                    .fetchSingle();
            return mapProvider(record);
        });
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
                .where(MODEL_PROVIDERS.CATEGORY.eq("llm")
                        .and(MODEL_PROVIDERS.ENABLED.isTrue())
                        .and(MODEL_PROVIDERS.API_KEY_ENC.ne("")))
                .orderBy(
                        MODEL_PROVIDERS.IS_DEFAULT.desc(),
                        MODEL_PROVIDERS.PRIORITY.asc(),
                        MODEL_PROVIDERS.WEIGHT.desc(),
                        MODEL_PROVIDERS.NAME.asc())
                .fetch(JooqModelCatalogRepository::mapProvider);
    }

    @Override
    public List<ModelProvider> listAllProviders() {
        return dsl.selectFrom(MODEL_PROVIDERS)
                .orderBy(
                        MODEL_PROVIDERS.CATEGORY.asc(),
                        MODEL_PROVIDERS.IS_DEFAULT.desc(),
                        MODEL_PROVIDERS.PRIORITY.asc(),
                        MODEL_PROVIDERS.NAME.asc())
                .fetch(JooqModelCatalogRepository::mapProvider);
    }

    @Override
    public List<ModelProvider> listAllProvidersByCategory(String category) {
        if (category == null || category.isBlank()) {
            return listAllProviders();
        }
        return dsl.selectFrom(MODEL_PROVIDERS)
                .where(MODEL_PROVIDERS.CATEGORY.eq(category.trim()))
                .orderBy(
                        MODEL_PROVIDERS.IS_DEFAULT.desc(),
                        MODEL_PROVIDERS.PRIORITY.asc(),
                        MODEL_PROVIDERS.NAME.asc())
                .fetch(JooqModelCatalogRepository::mapProvider);
    }

    @Override
    public List<ModelProvider> listEnabledProvidersByCategory(String category) {
        String cat = (category == null || category.isBlank()) ? "llm" : category.trim();
        return dsl.selectFrom(MODEL_PROVIDERS)
                .where(MODEL_PROVIDERS.CATEGORY.eq(cat)
                        .and(MODEL_PROVIDERS.ENABLED.isTrue())
                        .and(MODEL_PROVIDERS.API_KEY_ENC.ne("")))
                .orderBy(
                        MODEL_PROVIDERS.IS_DEFAULT.desc(),
                        MODEL_PROVIDERS.PRIORITY.asc(),
                        MODEL_PROVIDERS.WEIGHT.desc(),
                        MODEL_PROVIDERS.NAME.asc())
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
    public List<ProviderModel> listModels(UUID providerId, String modelType, Boolean enabledOnly) {
        List<Condition> conds = new ArrayList<>();
        if (providerId != null) {
            conds.add(PROVIDER_MODELS.PROVIDER_ID.eq(providerId));
        }
        if (modelType != null && !modelType.isBlank()) {
            conds.add(PROVIDER_MODELS.MODEL_TYPE.eq(modelType.trim()));
        }
        if (Boolean.TRUE.equals(enabledOnly)) {
            conds.add(PROVIDER_MODELS.ENABLED.isTrue());
            conds.add(MODEL_PROVIDERS.ENABLED.isTrue());
        }
        return dsl.select(
                        PROVIDER_MODELS.ID,
                        PROVIDER_MODELS.PROVIDER_ID,
                        MODEL_PROVIDERS.NAME.as("provider_name"),
                        PROVIDER_MODELS.MODEL_ID,
                        PROVIDER_MODELS.DISPLAY_NAME,
                        PROVIDER_MODELS.MODEL_TYPE,
                        PROVIDER_MODELS.MAX_INPUT_TOKENS,
                        PROVIDER_MODELS.MAX_OUTPUT_TOKENS,
                        PROVIDER_MODELS.EMBEDDING_DIMENSIONS,
                        PROVIDER_MODELS.SUPPORTS_REASONING,
                        PROVIDER_MODELS.SUPPORTS_VISION,
                        PROVIDER_MODELS.DEFAULT_REASONING_EFFORT,
                        PROVIDER_MODELS.IS_DEFAULT,
                        PROVIDER_MODELS.ENABLED,
                        PROVIDER_MODELS.SORT_ORDER,
                        PROVIDER_MODELS.CREATED_AT,
                        PROVIDER_MODELS.UPDATED_AT)
                .from(PROVIDER_MODELS)
                .join(MODEL_PROVIDERS).on(MODEL_PROVIDERS.ID.eq(PROVIDER_MODELS.PROVIDER_ID))
                .where(conds)
                .orderBy(
                        PROVIDER_MODELS.SORT_ORDER.asc(),
                        PROVIDER_MODELS.IS_DEFAULT.desc(),
                        PROVIDER_MODELS.MODEL_ID.asc())
                .fetch(JooqModelCatalogRepository::mapProviderModel);
    }

    @Override
    public Optional<ProviderModel> findModelById(UUID id) {
        DomainPreconditions.requireNonNull(id, "id");
        return dsl.select(
                        PROVIDER_MODELS.ID,
                        PROVIDER_MODELS.PROVIDER_ID,
                        MODEL_PROVIDERS.NAME.as("provider_name"),
                        PROVIDER_MODELS.MODEL_ID,
                        PROVIDER_MODELS.DISPLAY_NAME,
                        PROVIDER_MODELS.MODEL_TYPE,
                        PROVIDER_MODELS.MAX_INPUT_TOKENS,
                        PROVIDER_MODELS.MAX_OUTPUT_TOKENS,
                        PROVIDER_MODELS.EMBEDDING_DIMENSIONS,
                        PROVIDER_MODELS.SUPPORTS_REASONING,
                        PROVIDER_MODELS.SUPPORTS_VISION,
                        PROVIDER_MODELS.DEFAULT_REASONING_EFFORT,
                        PROVIDER_MODELS.IS_DEFAULT,
                        PROVIDER_MODELS.ENABLED,
                        PROVIDER_MODELS.SORT_ORDER,
                        PROVIDER_MODELS.CREATED_AT,
                        PROVIDER_MODELS.UPDATED_AT)
                .from(PROVIDER_MODELS)
                .join(MODEL_PROVIDERS).on(MODEL_PROVIDERS.ID.eq(PROVIDER_MODELS.PROVIDER_ID))
                .where(PROVIDER_MODELS.ID.eq(id))
                .fetchOptional(JooqModelCatalogRepository::mapProviderModel);
    }

    @Override
    public ProviderModel createModel(NewProviderModel model) {
        DomainPreconditions.requireNonNull(model, "model");
        UUID id = dsl.transactionResult(cfg -> {
            DSLContext tx = cfg.dsl();
            if (model.isDefault()) {
                tx.update(PROVIDER_MODELS)
                        .set(PROVIDER_MODELS.IS_DEFAULT, false)
                        .set(PROVIDER_MODELS.UPDATED_AT, OffsetDateTime.now(ZoneOffset.UTC))
                        .where(PROVIDER_MODELS.MODEL_TYPE.eq(model.modelType())
                                .and(PROVIDER_MODELS.IS_DEFAULT.isTrue()))
                        .execute();
            }
            return tx.insertInto(PROVIDER_MODELS)
                    .set(PROVIDER_MODELS.ID, UuidV7.next())
                    .set(PROVIDER_MODELS.PROVIDER_ID, model.providerId())
                    .set(PROVIDER_MODELS.MODEL_ID, model.modelId().trim())
                    .set(PROVIDER_MODELS.DISPLAY_NAME, model.displayName().trim())
                    .set(PROVIDER_MODELS.MODEL_TYPE, model.modelType())
                    .set(PROVIDER_MODELS.MAX_INPUT_TOKENS, model.maxInputTokens())
                    .set(PROVIDER_MODELS.MAX_OUTPUT_TOKENS, model.maxOutputTokens())
                    .set(PROVIDER_MODELS.EMBEDDING_DIMENSIONS, model.embeddingDimensions())
                    .set(PROVIDER_MODELS.SUPPORTS_REASONING, model.supportsReasoning())
                    .set(PROVIDER_MODELS.SUPPORTS_VISION, model.supportsVision())
                    .set(PROVIDER_MODELS.DEFAULT_REASONING_EFFORT, model.defaultReasoningEffort())
                    .set(PROVIDER_MODELS.IS_DEFAULT, model.isDefault())
                    .set(PROVIDER_MODELS.ENABLED, model.enabled())
                    .set(PROVIDER_MODELS.SORT_ORDER, model.sortOrder())
                    .returning(PROVIDER_MODELS.ID)
                    .fetchSingle(PROVIDER_MODELS.ID);
        });
        return findModelById(id).orElseThrow();
    }

    @Override
    public Optional<ProviderModel> updateModel(
            UUID id,
            UUID providerId,
            String modelId,
            String displayName,
            String modelType,
            Integer maxInputTokens,
            Integer maxOutputTokens,
            Integer embeddingDimensions,
            Boolean supportsReasoning,
            Boolean supportsVision,
            String defaultReasoningEffort,
            Boolean isDefault,
            Boolean enabled,
            Integer sortOrder) {
        DomainPreconditions.requireNonNull(id, "id");
        boolean updated = dsl.transactionResult(cfg -> {
            DSLContext tx = cfg.dsl();
            String existingType = tx.select(PROVIDER_MODELS.MODEL_TYPE)
                    .from(PROVIDER_MODELS)
                    .where(PROVIDER_MODELS.ID.eq(id))
                    .fetchOne(PROVIDER_MODELS.MODEL_TYPE);
            if (existingType == null) {
                return false;
            }
            String effectiveType = (modelType != null && !modelType.isBlank()) ? modelType.trim() : existingType;
            if (Boolean.TRUE.equals(isDefault)) {
                tx.update(PROVIDER_MODELS)
                        .set(PROVIDER_MODELS.IS_DEFAULT, false)
                        .set(PROVIDER_MODELS.UPDATED_AT, OffsetDateTime.now(ZoneOffset.UTC))
                        .where(PROVIDER_MODELS.MODEL_TYPE.eq(effectiveType)
                                .and(PROVIDER_MODELS.IS_DEFAULT.isTrue())
                                .and(PROVIDER_MODELS.ID.ne(id)))
                        .execute();
            }
            var step = tx.update(PROVIDER_MODELS)
                    .set(PROVIDER_MODELS.UPDATED_AT, OffsetDateTime.now(ZoneOffset.UTC));
            if (providerId != null) {
                step = step.set(PROVIDER_MODELS.PROVIDER_ID, providerId);
            }
            if (modelId != null && !modelId.isBlank()) {
                step = step.set(PROVIDER_MODELS.MODEL_ID, modelId.trim());
            }
            if (displayName != null && !displayName.isBlank()) {
                step = step.set(PROVIDER_MODELS.DISPLAY_NAME, displayName.trim());
            }
            if (modelType != null && !modelType.isBlank()) {
                step = step.set(PROVIDER_MODELS.MODEL_TYPE, modelType.trim());
            }
            if (maxInputTokens != null && maxInputTokens >= 0) {
                step = step.set(PROVIDER_MODELS.MAX_INPUT_TOKENS, maxInputTokens);
            }
            if (maxOutputTokens != null && maxOutputTokens >= 0) {
                step = step.set(PROVIDER_MODELS.MAX_OUTPUT_TOKENS, maxOutputTokens);
            }
            if (embeddingDimensions != null && embeddingDimensions >= 0) {
                step = step.set(PROVIDER_MODELS.EMBEDDING_DIMENSIONS, embeddingDimensions);
            }
            if (supportsReasoning != null) {
                step = step.set(PROVIDER_MODELS.SUPPORTS_REASONING, supportsReasoning);
            }
            if (supportsVision != null) {
                step = step.set(PROVIDER_MODELS.SUPPORTS_VISION, supportsVision);
            }
            if (defaultReasoningEffort != null && !defaultReasoningEffort.isBlank()) {
                step = step.set(PROVIDER_MODELS.DEFAULT_REASONING_EFFORT, defaultReasoningEffort.trim());
            }
            if (isDefault != null) {
                step = step.set(PROVIDER_MODELS.IS_DEFAULT, isDefault);
            }
            if (enabled != null) {
                step = step.set(PROVIDER_MODELS.ENABLED, enabled);
            }
            if (sortOrder != null) {
                step = step.set(PROVIDER_MODELS.SORT_ORDER, sortOrder);
            }
            return step.where(PROVIDER_MODELS.ID.eq(id)).execute() > 0;
        });
        return updated ? findModelById(id) : Optional.empty();
    }

    @Override
    public boolean deleteModel(UUID id) {
        DomainPreconditions.requireNonNull(id, "id");
        return dsl.deleteFrom(PROVIDER_MODELS)
                .where(PROVIDER_MODELS.ID.eq(id))
                .execute() > 0;
    }

    @Override
    public ModelPrice createPrice(NewModelPrice price) {
        DomainPreconditions.requireNonNull(price, "price");
        ModelPricesRecord record = dsl.insertInto(MODEL_PRICES)
                .set(MODEL_PRICES.ID, UuidV7.next())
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

    static ModelProvider mapProvider(ModelProvidersRecord r) {
        JSONB extra = r.getExtraConfig();
        return new ModelProvider(
                r.getId(),
                r.getName(),
                r.getCategory(),
                r.getProtocol(),
                r.getBaseUrl(),
                r.getApiKeyEnc(),
                r.getApiKeyHint(),
                r.getKeyVersion(),
                r.getWeight(),
                r.getPriority(),
                Boolean.TRUE.equals(r.getEnabled()),
                r.getRpmLimit(),
                r.getTpmLimit(),
                extra == null ? JsonObject.EMPTY_OBJECT : new JsonObject(extra.data()),
                Boolean.TRUE.equals(r.getIsDefault()),
                JooqSupport.toInstant(r.getCreatedAt()),
                JooqSupport.toInstant(r.getUpdatedAt()));
    }

    private static ProviderModel mapProviderModel(Record r) {
        return new ProviderModel(
                r.get(PROVIDER_MODELS.ID),
                r.get(PROVIDER_MODELS.PROVIDER_ID),
                r.get("provider_name", String.class),
                r.get(PROVIDER_MODELS.MODEL_ID),
                r.get(PROVIDER_MODELS.DISPLAY_NAME),
                r.get(PROVIDER_MODELS.MODEL_TYPE),
                r.get(PROVIDER_MODELS.MAX_INPUT_TOKENS),
                r.get(PROVIDER_MODELS.MAX_OUTPUT_TOKENS),
                r.get(PROVIDER_MODELS.EMBEDDING_DIMENSIONS),
                Boolean.TRUE.equals(r.get(PROVIDER_MODELS.SUPPORTS_REASONING)),
                Boolean.TRUE.equals(r.get(PROVIDER_MODELS.SUPPORTS_VISION)),
                r.get(PROVIDER_MODELS.DEFAULT_REASONING_EFFORT),
                Boolean.TRUE.equals(r.get(PROVIDER_MODELS.IS_DEFAULT)),
                Boolean.TRUE.equals(r.get(PROVIDER_MODELS.ENABLED)),
                r.get(PROVIDER_MODELS.SORT_ORDER),
                JooqSupport.toInstant(r.get(PROVIDER_MODELS.CREATED_AT)),
                JooqSupport.toInstant(r.get(PROVIDER_MODELS.UPDATED_AT)));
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
