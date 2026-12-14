package app.maltese.yuki.domain.account;

import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.time.Instant;
import java.util.UUID;

public record AdminSession(
        UUID id,
        UUID adminId,
        String deviceName,
        String ipAddress,
        String userAgent,
        Instant expiresAt,
        Instant revokedAt,
        Instant lastSeenAt,
        Instant createdAt
) {

    public AdminSession {
        DomainPreconditions.requireNonNull(id, "id");
        DomainPreconditions.requireNonNull(adminId, "adminId");
        deviceName = deviceName == null ? "" : deviceName;
        ipAddress = ipAddress == null ? "" : ipAddress;
        userAgent = userAgent == null ? "" : userAgent;
        DomainPreconditions.requireNonNull(expiresAt, "expiresAt");
        DomainPreconditions.requireNonNull(lastSeenAt, "lastSeenAt");
        DomainPreconditions.requireNonNull(createdAt, "createdAt");
    }

    public boolean isActive(Instant now) {
        Instant ref = now == null ? Instant.now() : now;
        return revokedAt == null && expiresAt.isAfter(ref);
    }
}
