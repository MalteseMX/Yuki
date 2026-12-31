package app.maltese.yuki.domain.catalog;

import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.RawJson;

import java.time.Instant;
import java.util.UUID;

public record ProviderModel(
        UUID id,
        UUID providerId,
        String providerName,
        String modelId,
        String displayName,
        String modelType,
        int maxInputTokens,
        int maxOutputTokens,
        int embeddingDimensions,
        boolean supportsReasoning,
        boolean supportsVision,
        String defaultReasoningEffort,
        boolean isDefault,
        boolean enabled,
        int sortOrder,
        RawJson metadata,
        Instant createdAt,
        Instant updatedAt
) {

    public ProviderModel(
            UUID id,
            UUID providerId,
            String providerName,
            String modelId,
            String displayName,
            String modelType,
            int maxInputTokens,
            int maxOutputTokens,
            int embeddingDimensions,
            boolean supportsReasoning,
            boolean supportsVision,
            String defaultReasoningEffort,
            boolean isDefault,
            boolean enabled,
            int sortOrder,
            Instant createdAt,
            Instant updatedAt) {
        this(id, providerId, providerName, modelId, displayName, modelType,
                maxInputTokens, maxOutputTokens, embeddingDimensions,
                supportsReasoning, supportsVision, defaultReasoningEffort,
                isDefault, enabled, sortOrder, RawJson.EMPTY_OBJECT, createdAt, updatedAt);
    }

    public ProviderModel {
        DomainPreconditions.requireNonNull(id, "id");
        DomainPreconditions.requireNonNull(providerId, "providerId");
        providerName = providerName == null ? "" : providerName;
        DomainPreconditions.requireNonBlank(modelId, "modelId");
        displayName = (displayName == null || displayName.isBlank()) ? modelId : displayName;
        modelType = (modelType == null || modelType.isBlank()) ? "chat" : modelType.trim();
        DomainPreconditions.requireNonNegative(maxInputTokens, "maxInputTokens");
        DomainPreconditions.requireNonNegative(maxOutputTokens, "maxOutputTokens");
        DomainPreconditions.requireNonNegative(embeddingDimensions, "embeddingDimensions");
        defaultReasoningEffort = (defaultReasoningEffort == null || defaultReasoningEffort.isBlank())
                ? "medium" : defaultReasoningEffort.trim();
        metadata = metadata == null ? RawJson.EMPTY_OBJECT : metadata;
        DomainPreconditions.requireNonNull(createdAt, "createdAt");
        DomainPreconditions.requireNonNull(updatedAt, "updatedAt");
    }
}
