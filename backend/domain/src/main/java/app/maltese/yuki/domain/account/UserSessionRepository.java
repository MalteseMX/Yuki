package app.maltese.yuki.domain.account;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface UserSessionRepository {

    UserSession create(UUID userId, String refreshTokenHash, String deviceInfo, Instant expiresAt);

    Optional<UserSession> findById(UUID sessionId);

    Optional<UserSession> findByRefreshTokenHash(String refreshTokenHash);

    boolean revoke(UUID sessionId, Instant revokedAt);
}
