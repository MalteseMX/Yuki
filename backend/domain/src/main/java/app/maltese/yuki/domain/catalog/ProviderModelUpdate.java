package app.maltese.yuki.domain.catalog;

import app.maltese.yuki.domain.shared.RawJson;

import java.util.UUID;

/**
 * Partial update command for {@link ProviderModel}. {@code null} fields leave existing values unchanged.
 */
public record ProviderModelUpdate(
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
        Integer sortOrder,
        RawJson metadata
) {

    public ProviderModelUpdate(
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
        this(providerId, modelId, displayName, modelType, maxInputTokens, maxOutputTokens,
                embeddingDimensions, supportsReasoning, supportsVision, defaultReasoningEffort,
                isDefault, enabled, sortOrder, null);
    }
}
