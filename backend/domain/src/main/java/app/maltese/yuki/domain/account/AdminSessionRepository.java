package app.maltese.yuki.domain.account;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AdminSessionRepository {

    AdminSession create(
            UUID adminId,
            String deviceName,
            String ipAddress,
            String userAgent,
            Instant expiresAt);

    Optional<AdminSession> findById(UUID id);

    List<AdminSession> listActiveByAdmin(UUID adminId, Instant now);

    void touchLastSeen(UUID sessionId, Instant lastSeenAt);

    void revoke(UUID id, Instant revokedAt);

    void revokeOthers(UUID adminId, UUID keepSessionId, Instant revokedAt);

    void revokeAllForAdmin(UUID adminId, Instant revokedAt);
}
