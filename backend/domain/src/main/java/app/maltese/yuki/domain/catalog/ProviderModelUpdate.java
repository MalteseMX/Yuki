package app.maltese.yuki.domain.catalog;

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
        Integer sortOrder
) {
}
