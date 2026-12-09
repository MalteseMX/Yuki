package app.maltese.yuki.domain.account;

import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.time.Instant;
import java.util.UUID;

public record UserSession(
        UUID id,
        UUID userId,
        String refreshTokenHash,
        String deviceId,
        String deviceName,
        DevicePlatform platform,
        Instant expiresAt,
        Instant lastSeenAt,
        Instant revokedAt,
        Instant createdAt
) {

    public UserSession {
        DomainPreconditions.requireNonNull(id, "id");
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonBlank(refreshTokenHash, "refreshTokenHash");
        deviceId = deviceId == null ? "" : deviceId;
        deviceName = deviceName == null ? "" : deviceName;
        DomainPreconditions.requireNonNull(platform, "platform");
        DomainPreconditions.requireNonNull(expiresAt, "expiresAt");
        DomainPreconditions.requireNonNull(lastSeenAt, "lastSeenAt");
        DomainPreconditions.requireNonNull(createdAt, "createdAt");
    }

    public boolean isActive(Instant now) {
        return revokedAt == null && expiresAt.isAfter(now);
    }
}
