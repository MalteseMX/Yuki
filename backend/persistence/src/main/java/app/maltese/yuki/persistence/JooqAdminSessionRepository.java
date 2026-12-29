package app.maltese.yuki.persistence;

import app.maltese.yuki.common.id.UuidV7;
import app.maltese.yuki.domain.account.AdminSession;
import app.maltese.yuki.domain.account.AdminSessionRepository;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.persistence.jooq.tables.records.AdminSessionsRecord;
import org.jooq.DSLContext;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static app.maltese.yuki.persistence.jooq.tables.AdminSessions.ADMIN_SESSIONS;

public final class JooqAdminSessionRepository implements AdminSessionRepository {

    private final DSLContext dsl;

    public JooqAdminSessionRepository(DSLContext dsl) {
        this.dsl = DomainPreconditions.requireNonNull(dsl, "dsl");
    }

    @Override
    public AdminSession create(
            UUID adminId,
            String deviceName,
            String ipAddress,
            String userAgent,
            Instant expiresAt) {
        DomainPreconditions.requireNonNull(adminId, "adminId");
        DomainPreconditions.requireNonNull(expiresAt, "expiresAt");
        AdminSessionsRecord record = dsl.insertInto(ADMIN_SESSIONS)
                .set(ADMIN_SESSIONS.ID, UuidV7.next())
                .set(ADMIN_SESSIONS.ADMIN_ID, adminId)
                .set(ADMIN_SESSIONS.DEVICE_NAME, deviceName == null ? "" : deviceName)
                .set(ADMIN_SESSIONS.IP_ADDRESS, ipAddress == null ? "" : ipAddress)
                .set(ADMIN_SESSIONS.USER_AGENT, userAgent == null ? "" : userAgent)
                .set(ADMIN_SESSIONS.EXPIRES_AT, JooqSupport.toOffsetDateTime(expiresAt))
                .returning()
                .fetchSingle();
        return map(record);
    }

    @Override
    public Optional<AdminSession> findById(UUID id) {
        DomainPreconditions.requireNonNull(id, "id");
        return dsl.selectFrom(ADMIN_SESSIONS)
                .where(ADMIN_SESSIONS.ID.eq(id))
                .fetchOptional(JooqAdminSessionRepository::map);
    }

    @Override
    public List<AdminSession> listActiveByAdmin(UUID adminId, Instant now) {
        DomainPreconditions.requireNonNull(adminId, "adminId");
        OffsetDateTime ref = JooqSupport.toOffsetDateTime(now == null ? Instant.now() : now);
        return dsl.selectFrom(ADMIN_SESSIONS)
                .where(ADMIN_SESSIONS.ADMIN_ID.eq(adminId)
                        .and(ADMIN_SESSIONS.REVOKED_AT.isNull())
                        .and(ADMIN_SESSIONS.EXPIRES_AT.gt(ref)))
                .orderBy(ADMIN_SESSIONS.LAST_SEEN_AT.desc(), ADMIN_SESSIONS.CREATED_AT.desc())
                .fetch(JooqAdminSessionRepository::map);
    }

    @Override
    public void touchLastSeen(UUID sessionId, Instant lastSeenAt) {
        DomainPreconditions.requireNonNull(sessionId, "sessionId");
        dsl.update(ADMIN_SESSIONS)
                .set(ADMIN_SESSIONS.LAST_SEEN_AT, JooqSupport.toOffsetDateTime(lastSeenAt == null ? Instant.now() : lastSeenAt))
                .where(ADMIN_SESSIONS.ID.eq(sessionId))
                .execute();
    }

    @Override
    public void revoke(UUID id, Instant revokedAt) {
        DomainPreconditions.requireNonNull(id, "id");
        dsl.update(ADMIN_SESSIONS)
                .set(ADMIN_SESSIONS.REVOKED_AT, JooqSupport.toOffsetDateTime(revokedAt == null ? Instant.now() : revokedAt))
                .where(ADMIN_SESSIONS.ID.eq(id).and(ADMIN_SESSIONS.REVOKED_AT.isNull()))
                .execute();
    }

    @Override
    public void revokeOthers(UUID adminId, UUID keepSessionId, Instant revokedAt) {
        DomainPreconditions.requireNonNull(adminId, "adminId");
        var cond = ADMIN_SESSIONS.ADMIN_ID.eq(adminId).and(ADMIN_SESSIONS.REVOKED_AT.isNull());
        if (keepSessionId != null) {
            cond = cond.and(ADMIN_SESSIONS.ID.ne(keepSessionId));
        }
        dsl.update(ADMIN_SESSIONS)
                .set(ADMIN_SESSIONS.REVOKED_AT, JooqSupport.toOffsetDateTime(revokedAt == null ? Instant.now() : revokedAt))
                .where(cond)
                .execute();
    }

    @Override
    public void revokeAllForAdmin(UUID adminId, Instant revokedAt) {
        revokeOthers(adminId, null, revokedAt);
    }

    private static AdminSession map(AdminSessionsRecord r) {
        return new AdminSession(
                r.getId(),
                r.getAdminId(),
                r.getDeviceName(),
                r.getIpAddress(),
                r.getUserAgent(),
                JooqSupport.toInstant(r.getExpiresAt()),
                JooqSupport.toInstant(r.getRevokedAt()),
                JooqSupport.toInstant(r.getLastSeenAt()),
                JooqSupport.toInstant(r.getCreatedAt()));
    }
}
