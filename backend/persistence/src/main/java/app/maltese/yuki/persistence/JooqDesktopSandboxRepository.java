package app.maltese.yuki.persistence;

import app.maltese.yuki.domain.desktop.DesktopSandbox;
import app.maltese.yuki.domain.desktop.DesktopSandboxRepository;
import app.maltese.yuki.domain.desktop.DesktopStatus;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.persistence.jooq.tables.records.DesktopSandboxesRecord;
import org.jooq.DSLContext;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static app.maltese.yuki.persistence.jooq.tables.DesktopSandboxes.DESKTOP_SANDBOXES;

public final class JooqDesktopSandboxRepository implements DesktopSandboxRepository {

    private final DSLContext dsl;

    public JooqDesktopSandboxRepository(DSLContext dsl) {
        this.dsl = DomainPreconditions.requireNonNull(dsl, "dsl");
    }

    @Override
    public Optional<DesktopSandbox> findByAssistantId(UUID userId, UUID assistantId) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        return dsl.selectFrom(DESKTOP_SANDBOXES)
                .where(DESKTOP_SANDBOXES.USER_ID.eq(userId)
                        .and(DESKTOP_SANDBOXES.ASSISTANT_ID.eq(assistantId)))
                .fetchOptional(JooqDesktopSandboxRepository::map);
    }

    @Override
    public Optional<DesktopSandbox> findByAssistantId(UUID assistantId) {
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        return dsl.selectFrom(DESKTOP_SANDBOXES)
                .where(DESKTOP_SANDBOXES.ASSISTANT_ID.eq(assistantId))
                .fetchOptional(JooqDesktopSandboxRepository::map);
    }

    @Override
    public DesktopSandbox upsert(DesktopSandbox sandbox) {
        DomainPreconditions.requireNonNull(sandbox, "sandbox");
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        DesktopSandboxesRecord rec = dsl.insertInto(DESKTOP_SANDBOXES)
                .set(DESKTOP_SANDBOXES.ID, sandbox.id())
                .set(DESKTOP_SANDBOXES.USER_ID, sandbox.userId())
                .set(DESKTOP_SANDBOXES.ASSISTANT_ID, sandbox.assistantId())
                .set(DESKTOP_SANDBOXES.EXTERNAL_ID, sandbox.externalId())
                .set(DESKTOP_SANDBOXES.TEMPLATE_ID, sandbox.templateId())
                .set(DESKTOP_SANDBOXES.STATUS, JooqSupport.wire(sandbox.status()))
                .set(DESKTOP_SANDBOXES.ERROR_MESSAGE, sandbox.errorMessage())
                .set(DESKTOP_SANDBOXES.DEK_WRAPPED, sandbox.dekWrapped())
                .set(DESKTOP_SANDBOXES.ENVD_TOKEN_ENC, sandbox.envdTokenEnc())
                .set(DESKTOP_SANDBOXES.TRAFFIC_TOKEN_ENC, sandbox.trafficTokenEnc())
                .set(DESKTOP_SANDBOXES.LAST_STARTED_AT, JooqSupport.toOffsetDateTime(sandbox.lastStartedAt()))
                .set(DESKTOP_SANDBOXES.PAUSED_AT, JooqSupport.toOffsetDateTime(sandbox.pausedAt()))
                .set(DESKTOP_SANDBOXES.LAST_BACKUP_AT, JooqSupport.toOffsetDateTime(sandbox.lastBackupAt()))
                .set(DESKTOP_SANDBOXES.CREATED_AT, JooqSupport.toOffsetDateTime(sandbox.createdAt()))
                .set(DESKTOP_SANDBOXES.UPDATED_AT, now)
                .onConflict(DESKTOP_SANDBOXES.ASSISTANT_ID)
                .doUpdate()
                .set(DESKTOP_SANDBOXES.EXTERNAL_ID, sandbox.externalId())
                .set(DESKTOP_SANDBOXES.TEMPLATE_ID, sandbox.templateId())
                .set(DESKTOP_SANDBOXES.STATUS, JooqSupport.wire(sandbox.status()))
                .set(DESKTOP_SANDBOXES.ERROR_MESSAGE, sandbox.errorMessage())
                .set(DESKTOP_SANDBOXES.DEK_WRAPPED, sandbox.dekWrapped())
                .set(DESKTOP_SANDBOXES.ENVD_TOKEN_ENC, sandbox.envdTokenEnc())
                .set(DESKTOP_SANDBOXES.TRAFFIC_TOKEN_ENC, sandbox.trafficTokenEnc())
                .set(DESKTOP_SANDBOXES.LAST_STARTED_AT, JooqSupport.toOffsetDateTime(sandbox.lastStartedAt()))
                .set(DESKTOP_SANDBOXES.PAUSED_AT, JooqSupport.toOffsetDateTime(sandbox.pausedAt()))
                .set(DESKTOP_SANDBOXES.LAST_BACKUP_AT, JooqSupport.toOffsetDateTime(sandbox.lastBackupAt()))
                .set(DESKTOP_SANDBOXES.UPDATED_AT, now)
                .returning()
                .fetchSingle();
        return map(rec);
    }

    @Override
    public Optional<DesktopSandbox> updateLifecycle(
            UUID assistantId,
            DesktopStatus status,
            String errorMessage,
            Instant lastStartedAt,
            Instant pausedAt,
            Instant lastBackupAt) {
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        DomainPreconditions.requireNonNull(status, "status");
        var step = dsl.update(DESKTOP_SANDBOXES)
                .set(DESKTOP_SANDBOXES.STATUS, JooqSupport.wire(status))
                .set(DESKTOP_SANDBOXES.ERROR_MESSAGE, errorMessage == null ? "" : errorMessage)
                .set(DESKTOP_SANDBOXES.UPDATED_AT, OffsetDateTime.now(ZoneOffset.UTC));
        if (lastStartedAt != null) {
            step = step.set(DESKTOP_SANDBOXES.LAST_STARTED_AT, JooqSupport.toOffsetDateTime(lastStartedAt));
        }
        if (pausedAt != null) {
            step = step.set(DESKTOP_SANDBOXES.PAUSED_AT, JooqSupport.toOffsetDateTime(pausedAt));
        }
        if (lastBackupAt != null) {
            step = step.set(DESKTOP_SANDBOXES.LAST_BACKUP_AT, JooqSupport.toOffsetDateTime(lastBackupAt));
        }
        return step.where(DESKTOP_SANDBOXES.ASSISTANT_ID.eq(assistantId))
                .returning()
                .fetchOptional(JooqDesktopSandboxRepository::map);
    }

    @Override
    public List<DesktopSandbox> listRunningStartedBefore(Instant cutoff, int limit) {
        DomainPreconditions.requireNonNull(cutoff, "cutoff");
        int bounded = Math.max(1, Math.min(200, limit));
        return dsl.selectFrom(DESKTOP_SANDBOXES)
                .where(DESKTOP_SANDBOXES.STATUS.eq(JooqSupport.wire(DesktopStatus.RUNNING))
                        .and(DESKTOP_SANDBOXES.LAST_STARTED_AT.isNotNull())
                        .and(DESKTOP_SANDBOXES.LAST_STARTED_AT.lt(JooqSupport.toOffsetDateTime(cutoff))))
                .orderBy(DESKTOP_SANDBOXES.LAST_STARTED_AT.asc())
                .limit(bounded)
                .fetch(JooqDesktopSandboxRepository::map);
    }

    private static DesktopSandbox map(DesktopSandboxesRecord r) {
        return new DesktopSandbox(
                r.getId(),
                r.getUserId(),
                r.getAssistantId(),
                r.getExternalId(),
                r.getTemplateId(),
                JooqSupport.wire(DesktopStatus.class, r.getStatus()),
                r.getErrorMessage(),
                r.getDekWrapped(),
                r.getEnvdTokenEnc(),
                r.getTrafficTokenEnc(),
                JooqSupport.toInstant(r.getLastStartedAt()),
                JooqSupport.toInstant(r.getPausedAt()),
                JooqSupport.toInstant(r.getLastBackupAt()),
                JooqSupport.toInstant(r.getCreatedAt()),
                JooqSupport.toInstant(r.getUpdatedAt()));
    }
}
