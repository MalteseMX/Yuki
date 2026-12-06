package app.maltese.yuki.persistence;

import app.maltese.yuki.domain.account.UserSession;
import app.maltese.yuki.domain.account.UserSessionRepository;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.persistence.jooq.tables.records.UserSessionsRecord;
import org.jooq.DSLContext;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static app.maltese.yuki.persistence.jooq.tables.UserSessions.USER_SESSIONS;

public final class JooqUserSessionRepository implements UserSessionRepository {

    private final DSLContext dsl;

    public JooqUserSessionRepository(DSLContext dsl) {
        this.dsl = DomainPreconditions.requireNonNull(dsl, "dsl");
    }

    @Override
    public UserSession create(UUID userId, String refreshTokenHash, String deviceInfo, Instant expiresAt) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonBlank(refreshTokenHash, "refreshTokenHash");
        DomainPreconditions.requireNonNull(expiresAt, "expiresAt");
        UserSessionsRecord record = dsl.insertInto(USER_SESSIONS)
                .set(USER_SESSIONS.USER_ID, userId)
                .set(USER_SESSIONS.REFRESH_TOKEN_HASH, refreshTokenHash)
                .set(USER_SESSIONS.DEVICE_INFO, deviceInfo == null ? "" : deviceInfo)
                .set(USER_SESSIONS.EXPIRES_AT, JooqSupport.toOffsetDateTime(expiresAt))
                .returning()
                .fetchSingle();
        return map(record);
    }

    @Override
    public Optional<UserSession> findById(UUID sessionId) {
        DomainPreconditions.requireNonNull(sessionId, "sessionId");
        return dsl.selectFrom(USER_SESSIONS)
                .where(USER_SESSIONS.ID.eq(sessionId))
                .fetchOptional(JooqUserSessionRepository::map);
    }

    @Override
    public Optional<UserSession> findByRefreshTokenHash(String refreshTokenHash) {
        DomainPreconditions.requireNonBlank(refreshTokenHash, "refreshTokenHash");
        return dsl.selectFrom(USER_SESSIONS)
                .where(USER_SESSIONS.REFRESH_TOKEN_HASH.eq(refreshTokenHash))
                .fetchOptional(JooqUserSessionRepository::map);
    }

    @Override
    public boolean revoke(UUID sessionId, Instant revokedAt) {
        DomainPreconditions.requireNonNull(sessionId, "sessionId");
        Instant ts = revokedAt == null ? Instant.now() : revokedAt;
        int updated = dsl.update(USER_SESSIONS)
                .set(USER_SESSIONS.REVOKED_AT, JooqSupport.toOffsetDateTime(ts))
                .where(USER_SESSIONS.ID.eq(sessionId).and(USER_SESSIONS.REVOKED_AT.isNull()))
                .execute();
        return updated > 0;
    }

    private static UserSession map(UserSessionsRecord r) {
        return new UserSession(
                r.getId(),
                r.getUserId(),
                r.getRefreshTokenHash(),
                r.getDeviceInfo(),
                JooqSupport.toInstant(r.getExpiresAt()),
                JooqSupport.toInstant(r.getRevokedAt()),
                JooqSupport.toInstant(r.getCreatedAt()));
    }
}
