package app.maltese.yuki.domain.audit;

import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.time.Instant;
import java.util.UUID;

/**
 * Versioned risk policy document persisted in {@code risk_policies} and hot-synced to all nodes
 * via Redis Pub/Sub ({@code yuki:{env}:policy:risk}).
 */
public record RiskPolicy(
        long version,
        boolean active,
        String specJson,
        String note,
        UUID createdBy,
        Instant createdAt
) {

    public RiskPolicy {
        DomainPreconditions.requirePositive(version, "version");
        specJson = (specJson == null || specJson.isBlank()) ? "{\"rules\":[]}" : specJson;
        note = note == null ? "" : note;
        DomainPreconditions.requireNonNull(createdAt, "createdAt");
    }
}
