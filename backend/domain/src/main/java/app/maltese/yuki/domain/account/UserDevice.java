package app.maltese.yuki.domain.account;

import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.time.Instant;
import java.util.UUID;

public record UserDevice(
        UUID id,
        UUID userId,
        String deviceId,
        DevicePlatform platform,
        String pushToken,
        Instant createdAt,
        Instant updatedAt
) {

    public UserDevice {
        DomainPreconditions.requireNonNull(id, "id");
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonBlank(deviceId, "deviceId");
        DomainPreconditions.requireNonNull(platform, "platform");
        pushToken = pushToken == null ? "" : pushToken;
        DomainPreconditions.requireNonNull(createdAt, "createdAt");
        DomainPreconditions.requireNonNull(updatedAt, "updatedAt");
    }
}
