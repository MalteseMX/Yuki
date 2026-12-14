package app.maltese.yuki.domain.catalog;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ModelCatalogRepository {

    ModelProvider createProvider(NewModelProvider provider);

    Optional<ModelProvider> findProviderById(UUID id);

    /**
     * Returns enabled LLM providers that have an API key configured, ordered by priority/weight.
     */
    List<ModelProvider> listEnabledProviders();

    List<ModelProvider> listAllProviders();

    default List<ModelProvider> listAllProvidersByCategory(String category) {
        if (category == null || category.isBlank()) {
            return listAllProviders();
        }
        return listAllProviders().stream()
                .filter(p -> category.equalsIgnoreCase(p.category()))
                .toList();
    }

    default List<ModelProvider> listEnabledProvidersByCategory(String category) {
        return listAllProvidersByCategory(category).stream()
                .filter(p -> p.enabled() && p.hasApiKey())
                .toList();
    }

    default Optional<ModelProvider> findDefaultEnabledProvider(String category) {
        List<ModelProvider> enabled = listEnabledProvidersByCategory(category);
        return enabled.stream()
                .filter(ModelProvider::isDefault)
                .findFirst()
                .or(() -> enabled.stream().findFirst());
    }

    ModelProvider updateProviderEnabled(UUID id, boolean enabled);

    default List<ProviderModel> listModels(UUID providerId, String modelType, Boolean enabledOnly) {
        return List.of();
    }

    default Optional<ProviderModel> findModelById(UUID id) {
        return Optional.empty();
    }

    default ProviderModel createModel(NewProviderModel model) {
        throw new UnsupportedOperationException("createModel not supported");
    }

    default Optional<ProviderModel> updateModel(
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
        throw new UnsupportedOperationException("updateModel not supported");
    }

    default boolean deleteModel(UUID id) {
        throw new UnsupportedOperationException("deleteModel not supported");
    }

    ModelPrice createPrice(NewModelPrice price);

    Optional<ModelPrice> findActivePrice(String modelName, Instant asOf);
}
