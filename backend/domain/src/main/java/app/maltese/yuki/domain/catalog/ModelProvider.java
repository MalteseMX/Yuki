package app.maltese.yuki.domain.catalog;

import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.time.Instant;
import java.util.UUID;

public record ModelProvider(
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
        Instant updatedAt
) {

    public ModelProvider {
        DomainPreconditions.requireNonNull(id, "id");
        DomainPreconditions.requireNonBlank(name, "name");
        protocol = (protocol == null || protocol.isBlank()) ? "openai_responses" : protocol;
        DomainPreconditions.requireNonBlank(baseUrl, "baseUrl");
        DomainPreconditions.requireNonBlank(apiKeyEnc, "apiKeyEnc");
        keyVersion = (keyVersion == null || keyVersion.isBlank()) ? "v1" : keyVersion;
        DomainPreconditions.requirePositive(weight, "weight");
        DomainPreconditions.requireNonNegative(rpmLimit, "rpmLimit");
        DomainPreconditions.requireNonNegative(tpmLimit, "tpmLimit");
        DomainPreconditions.requireNonNull(createdAt, "createdAt");
        DomainPreconditions.requireNonNull(updatedAt, "updatedAt");
    }
}
