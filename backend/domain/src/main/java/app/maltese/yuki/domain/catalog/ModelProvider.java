package app.maltese.yuki.domain.catalog;

import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.JsonObject;

import java.time.Instant;
import java.util.UUID;

public record ModelProvider(
        UUID id,
        String name,
        String category,
        String protocol,
        String baseUrl,
        String apiKeyEnc,
        String apiKeyHint,
        String keyVersion,
        int weight,
        int priority,
        boolean enabled,
        int rpmLimit,
        long tpmLimit,
        JsonObject extraConfig,
        boolean isDefault,
        Instant createdAt,
        Instant updatedAt
) {

    public ModelProvider {
        DomainPreconditions.requireNonNull(id, "id");
        DomainPreconditions.requireNonBlank(name, "name");
        category = (category == null || category.isBlank()) ? "llm" : category.trim();
        protocol = (protocol == null || protocol.isBlank())
                ? ("search".equals(category) ? "tavily" : "openai_responses")
                : protocol.trim();
        DomainPreconditions.requireNonBlank(baseUrl, "baseUrl");
        apiKeyEnc = apiKeyEnc == null ? "" : apiKeyEnc;
        apiKeyHint = apiKeyHint == null ? "" : apiKeyHint;
        keyVersion = (keyVersion == null || keyVersion.isBlank()) ? "v1" : keyVersion;
        DomainPreconditions.requirePositive(weight, "weight");
        DomainPreconditions.requireNonNegative(rpmLimit, "rpmLimit");
        DomainPreconditions.requireNonNegative(tpmLimit, "tpmLimit");
        extraConfig = extraConfig == null ? JsonObject.EMPTY_OBJECT : extraConfig;
        DomainPreconditions.requireNonNull(createdAt, "createdAt");
        DomainPreconditions.requireNonNull(updatedAt, "updatedAt");
    }

    public ModelProvider(
            UUID id,
            String name,
            String protocol,
            String baseUrl,
            String apiKeyEnc,
            String keyVersion,
            int weight,
            int priority,
            boolean enabled,
            int rpmLimit,
            long tpmLimit,
            Instant createdAt,
            Instant updatedAt) {
        this(
                id, name, "llm", protocol, baseUrl, apiKeyEnc, "", keyVersion,
                weight, priority, enabled, rpmLimit, tpmLimit, JsonObject.EMPTY_OBJECT, false,
                createdAt, updatedAt);
    }

    public boolean hasApiKey() {
        return apiKeyEnc != null && !apiKeyEnc.isBlank();
    }
}
