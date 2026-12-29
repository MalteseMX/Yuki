package app.maltese.yuki.domain.account;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface UserSessionRepository {

    UserSession create(
            UUID userId,
            String refreshTokenHash,
            String deviceId,
            String deviceName,
            DevicePlatform platform,
            Instant expiresAt);

    Optional<UserSession> findById(UUID sessionId);

    Optional<UserSession> findByRefreshTokenHash(String refreshTokenHash);

    List<UserSession> listActiveByUser(UUID userId, Instant now);

    void touchLastSeen(UUID sessionId, Instant lastSeenAt);

    boolean revoke(UUID sessionId, Instant revokedAt);

    int revokeOthers(UUID userId, UUID keepSessionId, Instant revokedAt);

    int revokeAllForUser(UUID userId, Instant revokedAt);
}
