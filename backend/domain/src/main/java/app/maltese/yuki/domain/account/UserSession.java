package app.maltese.yuki.domain.account;

import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.time.Instant;
import java.util.UUID;

public record UserSession(
        UUID id,
        UUID userId,
        String refreshTokenHash,
        String deviceInfo,
        Instant expiresAt,
        Instant revokedAt,
        Instant createdAt
) {

    public UserSession {
        DomainPreconditions.requireNonNull(id, "id");
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonBlank(refreshTokenHash, "refreshTokenHash");
        deviceInfo = deviceInfo == null ? "" : deviceInfo;
        DomainPreconditions.requireNonNull(expiresAt, "expiresAt");
        DomainPreconditions.requireNonNull(createdAt, "createdAt");
    }

    public boolean isActive(Instant now) {
        return revokedAt == null && expiresAt.isAfter(now);
    }
}
