package app.maltese.yuki.domain.catalog;

import app.maltese.yuki.domain.shared.DomainPreconditions;

public record NewModelProvider(
        String name,
        String protocol,
        String baseUrl,
        String apiKeyEnc,
        String keyVersion,
        int weight,
        int priority,
        boolean enabled,
        int rpmLimit,
        long tpmLimit
) {

    public NewModelProvider {
        DomainPreconditions.requireNonBlank(name, "name");
        protocol = (protocol == null || protocol.isBlank()) ? "openai_responses" : protocol;
        DomainPreconditions.requireNonBlank(baseUrl, "baseUrl");
        DomainPreconditions.requireNonBlank(apiKeyEnc, "apiKeyEnc");
        keyVersion = (keyVersion == null || keyVersion.isBlank()) ? "v1" : keyVersion;
        weight = weight <= 0 ? 100 : weight;
        DomainPreconditions.requireNonNegative(rpmLimit, "rpmLimit");
        DomainPreconditions.requireNonNegative(tpmLimit, "tpmLimit");
    }
}
