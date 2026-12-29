package app.maltese.yuki.persistence;

import app.maltese.yuki.domain.browser.BrowserSandbox;
import app.maltese.yuki.domain.browser.BrowserSandboxRepository;
import app.maltese.yuki.domain.browser.BrowserStatus;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.persistence.jooq.tables.records.BrowserSandboxesRecord;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static app.maltese.yuki.persistence.jooq.tables.BrowserSandboxes.BROWSER_SANDBOXES;

public final class JooqBrowserSandboxRepository implements BrowserSandboxRepository {

    private final DSLContext dsl;

    public JooqBrowserSandboxRepository(DSLContext dsl) {
        this.dsl = DomainPreconditions.requireNonNull(dsl, "dsl");
    }

    @Override
    public Optional<BrowserSandbox> findByAssistantId(UUID userId, UUID assistantId) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        return dsl.selectFrom(BROWSER_SANDBOXES)
                .where(BROWSER_SANDBOXES.USER_ID.eq(userId)
                        .and(BROWSER_SANDBOXES.ASSISTANT_ID.eq(assistantId)))
                .fetchOptional(JooqBrowserSandboxRepository::map);
    }

    @Override
    public Optional<BrowserSandbox> findByAssistantId(UUID assistantId) {
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        return dsl.selectFrom(BROWSER_SANDBOXES)
                .where(BROWSER_SANDBOXES.ASSISTANT_ID.eq(assistantId))
                .fetchOptional(JooqBrowserSandboxRepository::map);
    }

    @Override
    public BrowserSandbox upsert(BrowserSandbox sandbox) {
        DomainPreconditions.requireNonNull(sandbox, "sandbox");
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        OffsetDateTime activeAt = JooqSupport.toOffsetDateTime(
                sandbox.lastActiveAt() != null ? sandbox.lastActiveAt() : sandbox.lastStartedAt());
        BrowserSandboxesRecord rec = dsl.insertInto(BROWSER_SANDBOXES)
                .set(BROWSER_SANDBOXES.ID, sandbox.id())
                .set(BROWSER_SANDBOXES.USER_ID, sandbox.userId())
                .set(BROWSER_SANDBOXES.ASSISTANT_ID, sandbox.assistantId())
                .set(BROWSER_SANDBOXES.EXTERNAL_ID, sandbox.externalId())
                .set(BROWSER_SANDBOXES.TEMPLATE_ID, sandbox.templateId())
                .set(BROWSER_SANDBOXES.STATUS, JooqSupport.wire(sandbox.status()))
                .set(BROWSER_SANDBOXES.ERROR_MESSAGE, sandbox.errorMessage())
                .set(BROWSER_SANDBOXES.DEK_WRAPPED, sandbox.dekWrapped())
                .set(BROWSER_SANDBOXES.ENVD_TOKEN_ENC, sandbox.envdTokenEnc())
                .set(BROWSER_SANDBOXES.TRAFFIC_TOKEN_ENC, sandbox.trafficTokenEnc())
                .set(BROWSER_SANDBOXES.LAST_STARTED_AT, JooqSupport.toOffsetDateTime(sandbox.lastStartedAt()))
                .set(BROWSER_SANDBOXES.LAST_ACTIVE_AT, activeAt)
                .set(BROWSER_SANDBOXES.PAUSED_AT, JooqSupport.toOffsetDateTime(sandbox.pausedAt()))
                .set(BROWSER_SANDBOXES.LAST_BACKUP_AT, JooqSupport.toOffsetDateTime(sandbox.lastBackupAt()))
                .set(BROWSER_SANDBOXES.CREATED_AT, JooqSupport.toOffsetDateTime(sandbox.createdAt()))
                .set(BROWSER_SANDBOXES.UPDATED_AT, now)
                .onConflict(BROWSER_SANDBOXES.ASSISTANT_ID)
                .doUpdate()
                .set(BROWSER_SANDBOXES.EXTERNAL_ID, sandbox.externalId())
                .set(BROWSER_SANDBOXES.TEMPLATE_ID, sandbox.templateId())
                .set(BROWSER_SANDBOXES.STATUS, JooqSupport.wire(sandbox.status()))
                .set(BROWSER_SANDBOXES.ERROR_MESSAGE, sandbox.errorMessage())
                .set(BROWSER_SANDBOXES.DEK_WRAPPED, sandbox.dekWrapped())
                .set(BROWSER_SANDBOXES.ENVD_TOKEN_ENC, sandbox.envdTokenEnc())
                .set(BROWSER_SANDBOXES.TRAFFIC_TOKEN_ENC, sandbox.trafficTokenEnc())
                .set(BROWSER_SANDBOXES.LAST_STARTED_AT, JooqSupport.toOffsetDateTime(sandbox.lastStartedAt()))
                .set(BROWSER_SANDBOXES.LAST_ACTIVE_AT, activeAt)
                .set(BROWSER_SANDBOXES.PAUSED_AT, JooqSupport.toOffsetDateTime(sandbox.pausedAt()))
                .set(BROWSER_SANDBOXES.LAST_BACKUP_AT, JooqSupport.toOffsetDateTime(sandbox.lastBackupAt()))
                .set(BROWSER_SANDBOXES.UPDATED_AT, now)
                .returning()
                .fetchSingle();
        return map(rec);
    }

    @Override
    public Optional<BrowserSandbox> updateLifecycle(
            UUID assistantId,
            BrowserStatus status,
            String errorMessage,
            Instant lastStartedAt,
            Instant pausedAt,
            Instant lastBackupAt) {
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        DomainPreconditions.requireNonNull(status, "status");
        var step = dsl.update(BROWSER_SANDBOXES)
                .set(BROWSER_SANDBOXES.STATUS, JooqSupport.wire(status))
                .set(BROWSER_SANDBOXES.ERROR_MESSAGE, errorMessage == null ? "" : errorMessage)
                .set(BROWSER_SANDBOXES.UPDATED_AT, OffsetDateTime.now(ZoneOffset.UTC));
        if (lastStartedAt != null) {
            OffsetDateTime started = JooqSupport.toOffsetDateTime(lastStartedAt);
            step = step.set(BROWSER_SANDBOXES.LAST_STARTED_AT, started)
                    .set(BROWSER_SANDBOXES.LAST_ACTIVE_AT, started);
        }
        if (pausedAt != null) {
            step = step.set(BROWSER_SANDBOXES.PAUSED_AT, JooqSupport.toOffsetDateTime(pausedAt));
        }
        if (lastBackupAt != null) {
            step = step.set(BROWSER_SANDBOXES.LAST_BACKUP_AT, JooqSupport.toOffsetDateTime(lastBackupAt));
        }
        return step.where(BROWSER_SANDBOXES.ASSISTANT_ID.eq(assistantId))
                .returning()
                .fetchOptional(JooqBrowserSandboxRepository::map);
    }

    @Override
    public void touchLastActive(UUID assistantId, Instant activeAt) {
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        OffsetDateTime ts = JooqSupport.toOffsetDateTime(activeAt == null ? Instant.now() : activeAt);
        dsl.update(BROWSER_SANDBOXES)
                .set(BROWSER_SANDBOXES.LAST_ACTIVE_AT, ts)
                .set(BROWSER_SANDBOXES.UPDATED_AT, OffsetDateTime.now(ZoneOffset.UTC))
                .where(BROWSER_SANDBOXES.ASSISTANT_ID.eq(assistantId)
                        .and(BROWSER_SANDBOXES.STATUS.eq(JooqSupport.wire(BrowserStatus.RUNNING))))
                .execute();
    }

    @Override
    public List<BrowserSandbox> listRunningStartedBefore(Instant cutoff, int limit) {
        DomainPreconditions.requireNonNull(cutoff, "cutoff");
        int bounded = Math.max(1, Math.min(200, limit));
        var effectiveActive = DSL.coalesce(BROWSER_SANDBOXES.LAST_ACTIVE_AT, BROWSER_SANDBOXES.LAST_STARTED_AT);
        return dsl.selectFrom(BROWSER_SANDBOXES)
                .where(BROWSER_SANDBOXES.STATUS.eq(JooqSupport.wire(BrowserStatus.RUNNING))
                        .and(effectiveActive.isNotNull())
                        .and(effectiveActive.lt(JooqSupport.toOffsetDateTime(cutoff))))
                .orderBy(effectiveActive.asc())
                .limit(bounded)
                .fetch(JooqBrowserSandboxRepository::map);
    }

    private static BrowserSandbox map(BrowserSandboxesRecord r) {
        Instant started = JooqSupport.toInstant(r.getLastStartedAt());
        Instant active = JooqSupport.toInstant(r.getLastActiveAt());
        return new BrowserSandbox(
                r.getId(),
                r.getUserId(),
                r.getAssistantId(),
                r.getExternalId(),
                r.getTemplateId(),
                JooqSupport.wire(BrowserStatus.class, r.getStatus()),
                r.getErrorMessage(),
                r.getDekWrapped(),
                r.getEnvdTokenEnc(),
                r.getTrafficTokenEnc(),
                started,
                active != null ? active : started,
                JooqSupport.toInstant(r.getPausedAt()),
                JooqSupport.toInstant(r.getLastBackupAt()),
                JooqSupport.toInstant(r.getCreatedAt()),
                JooqSupport.toInstant(r.getUpdatedAt()));
    }
}
