package app.maltese.yuki.domain.catalog;

import app.maltese.yuki.domain.shared.JsonObject;

/**
 * Partial update command for {@link ModelProvider}. {@code null} fields leave existing values unchanged.
 */
public record ProviderUpdate(
        String name,
        String baseUrl,
        String apiKeyEnc,
        String apiKeyHint,
        String keyVersion,
        boolean clearApiKey,
        Integer weight,
        Integer priority,
        Boolean enabled,
        Integer rpmLimit,
        Long tpmLimit,
        JsonObject extraConfig,
        Boolean isDefault
) {
}
