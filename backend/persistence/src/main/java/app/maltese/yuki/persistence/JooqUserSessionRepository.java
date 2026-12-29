package app.maltese.yuki.persistence;

import app.maltese.yuki.common.id.UuidV7;
import app.maltese.yuki.domain.account.DevicePlatform;
import app.maltese.yuki.domain.account.UserSession;
import app.maltese.yuki.domain.account.UserSessionRepository;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.persistence.jooq.tables.records.UserSessionsRecord;
import org.jooq.DSLContext;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static app.maltese.yuki.persistence.jooq.tables.UserSessions.USER_SESSIONS;

public final class JooqUserSessionRepository implements UserSessionRepository {

    private final DSLContext dsl;

    public JooqUserSessionRepository(DSLContext dsl) {
        this.dsl = DomainPreconditions.requireNonNull(dsl, "dsl");
    }

    @Override
    public UserSession create(
            UUID userId,
            String refreshTokenHash,
            String deviceId,
            String deviceName,
            DevicePlatform platform,
            Instant expiresAt) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonBlank(refreshTokenHash, "refreshTokenHash");
        DomainPreconditions.requireNonNull(platform, "platform");
        DomainPreconditions.requireNonNull(expiresAt, "expiresAt");
        UserSessionsRecord record = dsl.insertInto(USER_SESSIONS)
                .set(USER_SESSIONS.ID, UuidV7.next())
                .set(USER_SESSIONS.USER_ID, userId)
                .set(USER_SESSIONS.REFRESH_TOKEN_HASH, refreshTokenHash)
                .set(USER_SESSIONS.DEVICE_ID, deviceId == null ? "" : deviceId)
                .set(USER_SESSIONS.DEVICE_NAME, deviceName == null ? "" : deviceName)
                .set(USER_SESSIONS.PLATFORM, JooqSupport.wire(platform))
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
    public List<UserSession> listActiveByUser(UUID userId, Instant now) {
        DomainPreconditions.requireNonNull(userId, "userId");
        Instant ts = now == null ? Instant.now() : now;
        return dsl.selectFrom(USER_SESSIONS)
                .where(USER_SESSIONS.USER_ID.eq(userId)
                        .and(USER_SESSIONS.REVOKED_AT.isNull())
                        .and(USER_SESSIONS.EXPIRES_AT.gt(JooqSupport.toOffsetDateTime(ts))))
                .orderBy(USER_SESSIONS.LAST_SEEN_AT.desc())
                .fetch(JooqUserSessionRepository::map);
    }

    @Override
    public void touchLastSeen(UUID sessionId, Instant lastSeenAt) {
        DomainPreconditions.requireNonNull(sessionId, "sessionId");
        Instant ts = lastSeenAt == null ? Instant.now() : lastSeenAt;
        dsl.update(USER_SESSIONS)
                .set(USER_SESSIONS.LAST_SEEN_AT, JooqSupport.toOffsetDateTime(ts))
                .where(USER_SESSIONS.ID.eq(sessionId))
                .execute();
    }

    @Override
    public boolean revoke(UUID sessionId, Instant revokedAt) {
        DomainPreconditions.requireNonNull(sessionId, "sessionId");
        Instant ts = revokedAt == null ? Instant.now() : revokedAt;
        return dsl.update(USER_SESSIONS)
                .set(USER_SESSIONS.REVOKED_AT, JooqSupport.toOffsetDateTime(ts))
                .where(USER_SESSIONS.ID.eq(sessionId).and(USER_SESSIONS.REVOKED_AT.isNull()))
                .execute() > 0;
    }

    @Override
    public int revokeOthers(UUID userId, UUID keepSessionId, Instant revokedAt) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(keepSessionId, "keepSessionId");
        Instant ts = revokedAt == null ? Instant.now() : revokedAt;
        return dsl.update(USER_SESSIONS)
                .set(USER_SESSIONS.REVOKED_AT, JooqSupport.toOffsetDateTime(ts))
                .where(USER_SESSIONS.USER_ID.eq(userId)
                        .and(USER_SESSIONS.ID.ne(keepSessionId))
                        .and(USER_SESSIONS.REVOKED_AT.isNull()))
                .execute();
    }

    @Override
    public int revokeAllForUser(UUID userId, Instant revokedAt) {
        DomainPreconditions.requireNonNull(userId, "userId");
        Instant ts = revokedAt == null ? Instant.now() : revokedAt;
        return dsl.update(USER_SESSIONS)
                .set(USER_SESSIONS.REVOKED_AT, JooqSupport.toOffsetDateTime(ts))
                .where(USER_SESSIONS.USER_ID.eq(userId)
                        .and(USER_SESSIONS.REVOKED_AT.isNull()))
                .execute();
    }

    private static UserSession map(UserSessionsRecord r) {
        return new UserSession(
                r.getId(),
                r.getUserId(),
                r.getRefreshTokenHash(),
                r.getDeviceId(),
                r.getDeviceName(),
                JooqSupport.wire(DevicePlatform.class, r.getPlatform()),
                JooqSupport.toInstant(r.getExpiresAt()),
                JooqSupport.toInstant(r.getLastSeenAt()),
                JooqSupport.toInstant(r.getRevokedAt()),
                JooqSupport.toInstant(r.getCreatedAt()));
    }
}
