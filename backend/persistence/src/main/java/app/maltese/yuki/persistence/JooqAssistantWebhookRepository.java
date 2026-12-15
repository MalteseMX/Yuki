package app.maltese.yuki.persistence;

import app.maltese.yuki.common.id.UuidV7;
import app.maltese.yuki.domain.assistant.AssistantWebhook;
import app.maltese.yuki.domain.assistant.AssistantWebhookRepository;
import app.maltese.yuki.domain.assistant.AssistantWebhookUpdate;
import app.maltese.yuki.domain.assistant.NewAssistantWebhook;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.persistence.jooq.tables.records.AssistantWebhooksRecord;
import org.jooq.DSLContext;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static app.maltese.yuki.persistence.jooq.tables.AssistantWebhooks.ASSISTANT_WEBHOOKS;

public final class JooqAssistantWebhookRepository implements AssistantWebhookRepository {

    private final DSLContext dsl;

    public JooqAssistantWebhookRepository(DSLContext dsl) {
        this.dsl = DomainPreconditions.requireNonNull(dsl, "dsl");
    }

    @Override
    public AssistantWebhook create(NewAssistantWebhook webhook) {
        DomainPreconditions.requireNonNull(webhook, "webhook");
        AssistantWebhooksRecord record = dsl.insertInto(ASSISTANT_WEBHOOKS)
                .set(ASSISTANT_WEBHOOKS.ID, UuidV7.next())
                .set(ASSISTANT_WEBHOOKS.USER_ID, webhook.userId())
                .set(ASSISTANT_WEBHOOKS.ASSISTANT_ID, webhook.assistantId())
                .set(ASSISTANT_WEBHOOKS.NAME, webhook.name().trim())
                .set(ASSISTANT_WEBHOOKS.DESCRIPTION, webhook.description())
                .set(ASSISTANT_WEBHOOKS.TOKEN_HASH, webhook.tokenHash())
                .set(ASSISTANT_WEBHOOKS.TOKEN_PREFIX, webhook.tokenPrefix())
                .returning()
                .fetchSingle();
        return map(record);
    }

    @Override
    public Optional<AssistantWebhook> findById(UUID userId, UUID webhookId) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(webhookId, "webhookId");
        return dsl.selectFrom(ASSISTANT_WEBHOOKS)
                .where(ASSISTANT_WEBHOOKS.USER_ID.eq(userId)
                        .and(ASSISTANT_WEBHOOKS.ID.eq(webhookId))
                        .and(ASSISTANT_WEBHOOKS.DELETED_AT.isNull()))
                .fetchOptional(JooqAssistantWebhookRepository::map);
    }

    @Override
    public Optional<AssistantWebhook> findActiveByTokenHash(String tokenHash) {
        DomainPreconditions.requireNonBlank(tokenHash, "tokenHash");
        return dsl.selectFrom(ASSISTANT_WEBHOOKS)
                .where(ASSISTANT_WEBHOOKS.TOKEN_HASH.eq(tokenHash)
                        .and(ASSISTANT_WEBHOOKS.ENABLED.isTrue())
                        .and(ASSISTANT_WEBHOOKS.DISABLED_BY_ADMIN.isFalse())
                        .and(ASSISTANT_WEBHOOKS.DELETED_AT.isNull()))
                .fetchOptional(JooqAssistantWebhookRepository::map);
    }

    @Override
    public List<AssistantWebhook> listByAssistant(UUID userId, UUID assistantId) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        return dsl.selectFrom(ASSISTANT_WEBHOOKS)
                .where(ASSISTANT_WEBHOOKS.USER_ID.eq(userId)
                        .and(ASSISTANT_WEBHOOKS.ASSISTANT_ID.eq(assistantId))
                        .and(ASSISTANT_WEBHOOKS.DELETED_AT.isNull()))
                .orderBy(ASSISTANT_WEBHOOKS.CREATED_AT.desc())
                .fetch(JooqAssistantWebhookRepository::map);
    }

    @Override
    public Optional<AssistantWebhook> update(UUID userId, UUID webhookId, AssistantWebhookUpdate patch) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(webhookId, "webhookId");
        DomainPreconditions.requireNonNull(patch, "patch");
        return dsl.transactionResult(cfg -> {
            DSLContext tx = cfg.dsl();
            AssistantWebhooksRecord existing = tx.selectFrom(ASSISTANT_WEBHOOKS)
                    .where(ASSISTANT_WEBHOOKS.USER_ID.eq(userId)
                            .and(ASSISTANT_WEBHOOKS.ID.eq(webhookId))
                            .and(ASSISTANT_WEBHOOKS.DELETED_AT.isNull()))
                    .fetchOne();
            if (existing == null) {
                return Optional.empty();
            }
            OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
            AssistantWebhooksRecord updated = tx.update(ASSISTANT_WEBHOOKS)
                    .set(ASSISTANT_WEBHOOKS.NAME,
                            patch.name() == null || patch.name().isBlank() ? existing.getName() : patch.name().trim())
                    .set(ASSISTANT_WEBHOOKS.DESCRIPTION,
                            patch.description() == null ? existing.getDescription() : patch.description().trim())
                    .set(ASSISTANT_WEBHOOKS.ENABLED,
                            patch.enabled() == null ? existing.getEnabled() : patch.enabled())
                    .set(ASSISTANT_WEBHOOKS.UPDATED_AT, now)
                    .where(ASSISTANT_WEBHOOKS.ID.eq(webhookId))
                    .returning()
                    .fetchSingle();
            return Optional.of(map(updated));
        });
    }

    @Override
    public Optional<AssistantWebhook> rotateToken(
            UUID userId, UUID webhookId, String newTokenHash, String newTokenPrefix) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(webhookId, "webhookId");
        DomainPreconditions.requireNonBlank(newTokenHash, "newTokenHash");
        DomainPreconditions.requireNonBlank(newTokenPrefix, "newTokenPrefix");
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        return dsl.update(ASSISTANT_WEBHOOKS)
                .set(ASSISTANT_WEBHOOKS.TOKEN_HASH, newTokenHash)
                .set(ASSISTANT_WEBHOOKS.TOKEN_PREFIX, newTokenPrefix)
                .set(ASSISTANT_WEBHOOKS.UPDATED_AT, now)
                .where(ASSISTANT_WEBHOOKS.USER_ID.eq(userId)
                        .and(ASSISTANT_WEBHOOKS.ID.eq(webhookId))
                        .and(ASSISTANT_WEBHOOKS.DELETED_AT.isNull()))
                .returning()
                .fetchOptional(JooqAssistantWebhookRepository::map);
    }

    @Override
    public void recordTrigger(UUID webhookId, Instant triggeredAt, String status, String error) {
        DomainPreconditions.requireNonNull(webhookId, "webhookId");
        OffsetDateTime ts = JooqSupport.toOffsetDateTime(triggeredAt == null ? Instant.now() : triggeredAt);
        dsl.update(ASSISTANT_WEBHOOKS)
                .set(ASSISTANT_WEBHOOKS.TRIGGER_COUNT, ASSISTANT_WEBHOOKS.TRIGGER_COUNT.plus(1L))
                .set(ASSISTANT_WEBHOOKS.LAST_TRIGGERED_AT, ts)
                .set(ASSISTANT_WEBHOOKS.LAST_STATUS, status == null ? "ok" : status)
                .set(ASSISTANT_WEBHOOKS.LAST_ERROR, error == null ? "" : error)
                .set(ASSISTANT_WEBHOOKS.UPDATED_AT, ts)
                .where(ASSISTANT_WEBHOOKS.ID.eq(webhookId))
                .execute();
    }

    @Override
    public boolean softDelete(UUID userId, UUID webhookId) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(webhookId, "webhookId");
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        return dsl.update(ASSISTANT_WEBHOOKS)
                .set(ASSISTANT_WEBHOOKS.DELETED_AT, now)
                .set(ASSISTANT_WEBHOOKS.UPDATED_AT, now)
                .where(ASSISTANT_WEBHOOKS.USER_ID.eq(userId)
                        .and(ASSISTANT_WEBHOOKS.ID.eq(webhookId))
                        .and(ASSISTANT_WEBHOOKS.DELETED_AT.isNull()))
                .execute() > 0;
    }

    private static AssistantWebhook map(AssistantWebhooksRecord r) {
        return new AssistantWebhook(
                r.getId(),
                r.getUserId(),
                r.getAssistantId(),
                r.getName(),
                r.getDescription(),
                r.getTokenHash(),
                r.getTokenPrefix(),
                Boolean.TRUE.equals(r.getEnabled()),
                Boolean.TRUE.equals(r.getDisabledByAdmin()),
                r.getTriggerCount(),
                JooqSupport.toInstant(r.getLastTriggeredAt()),
                r.getLastStatus(),
                r.getLastError(),
                JooqSupport.toInstant(r.getCreatedAt()),
                JooqSupport.toInstant(r.getUpdatedAt()));
    }
}
