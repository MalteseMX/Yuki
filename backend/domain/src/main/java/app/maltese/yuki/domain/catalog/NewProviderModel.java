package app.maltese.yuki.domain.catalog;

import app.maltese.yuki.domain.shared.DomainPreconditions;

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
        int sortOrder
) {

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
    }
}
