package app.maltese.yuki.domain.catalog;

import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.RawJson;

import java.util.UUID;

public record NewProviderModel(
        UUID providerId,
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
        RawJson metadata
) {

    public NewProviderModel(
            UUID providerId,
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
            int sortOrder) {
        this(providerId, modelId, displayName, modelType, maxInputTokens, maxOutputTokens,
                embeddingDimensions, supportsReasoning, supportsVision, defaultReasoningEffort,
                isDefault, enabled, sortOrder, RawJson.EMPTY_OBJECT);
    }

    public NewProviderModel {
        DomainPreconditions.requireNonNull(providerId, "providerId");
        DomainPreconditions.requireNonBlank(modelId, "modelId");
        displayName = (displayName == null || displayName.isBlank()) ? modelId.trim() : displayName.trim();
        modelType = (modelType == null || modelType.isBlank()) ? "chat" : modelType.trim();
        DomainPreconditions.requireNonNegative(maxInputTokens, "maxInputTokens");
        DomainPreconditions.requireNonNegative(maxOutputTokens, "maxOutputTokens");
        DomainPreconditions.requireNonNegative(embeddingDimensions, "embeddingDimensions");
        defaultReasoningEffort = (defaultReasoningEffort == null || defaultReasoningEffort.isBlank())
                ? ("embedding".equals(modelType) ? "off" : "medium")
                : defaultReasoningEffort.trim();
        metadata = metadata == null ? RawJson.EMPTY_OBJECT : metadata;
    }
}
