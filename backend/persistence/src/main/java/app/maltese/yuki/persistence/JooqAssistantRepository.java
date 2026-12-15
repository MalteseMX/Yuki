package app.maltese.yuki.persistence;

import app.maltese.yuki.common.id.UuidV7;
import app.maltese.yuki.domain.assistant.Assistant;
import app.maltese.yuki.domain.assistant.AssistantMessage;
import app.maltese.yuki.domain.assistant.AssistantRepository;
import app.maltese.yuki.domain.assistant.AssistantUpdate;
import app.maltese.yuki.domain.assistant.MessageRole;
import app.maltese.yuki.domain.assistant.MessageSenderType;
import app.maltese.yuki.domain.assistant.NewAssistant;
import app.maltese.yuki.domain.assistant.NewAssistantMessage;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.JsonObject;
import app.maltese.yuki.persistence.jooq.tables.records.AssistantsRecord;
import app.maltese.yuki.persistence.jooq.tables.records.MessagesRecord;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.UpdateSetMoreStep;
import org.jooq.impl.DSL;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static app.maltese.yuki.persistence.jooq.tables.Assistants.ASSISTANTS;
import static app.maltese.yuki.persistence.jooq.tables.Messages.MESSAGES;

public final class JooqAssistantRepository implements AssistantRepository {

    private final DSLContext dsl;

    public JooqAssistantRepository(DSLContext dsl) {
        this.dsl = DomainPreconditions.requireNonNull(dsl, "dsl");
    }

    @Override
    public Assistant create(NewAssistant assistant) {
        DomainPreconditions.requireNonNull(assistant, "assistant");
        AssistantsRecord record = dsl.insertInto(ASSISTANTS)
                .set(ASSISTANTS.ID, UuidV7.next())
                .set(ASSISTANTS.USER_ID, assistant.userId())
                .set(ASSISTANTS.NAME, assistant.name().trim())
                .set(ASSISTANTS.AVATAR_ASSET_ID, assistant.avatarAssetId())
                .set(ASSISTANTS.BIO, assistant.bio())
                .set(ASSISTANTS.SYSTEM_PROMPT, assistant.systemPrompt())
                .set(ASSISTANTS.MODEL_NAME, assistant.modelName())
                .set(ASSISTANTS.MODEL_CONFIG, JooqSupport.toJsonb(assistant.modelConfig()))
                .set(ASSISTANTS.TOOL_CONFIG, JooqSupport.toJsonb(assistant.toolConfig()))
                .returning()
                .fetchSingle();
        return mapAssistant(record);
    }

    @Override
    public Optional<Assistant> findById(UUID userId, UUID assistantId) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        return dsl.selectFrom(ASSISTANTS)
                .where(ASSISTANTS.USER_ID.eq(userId)
                        .and(ASSISTANTS.ID.eq(assistantId))
                        .and(ASSISTANTS.DELETED_AT.isNull()))
                .fetchOptional(JooqAssistantRepository::mapAssistant);
    }

    @Override
    public List<Assistant> listByUser(UUID userId, Boolean archived) {
        DomainPreconditions.requireNonNull(userId, "userId");
        Condition where = ASSISTANTS.USER_ID.eq(userId).and(ASSISTANTS.DELETED_AT.isNull());
        if (archived != null) {
            where = where.and(ASSISTANTS.ARCHIVED.eq(archived));
        }
        return dsl.selectFrom(ASSISTANTS)
                .where(where)
                .orderBy(
                        ASSISTANTS.PINNED.desc(),
                        ASSISTANTS.LAST_MESSAGE_AT.desc().nullsLast(),
                        ASSISTANTS.UPDATED_AT.desc())
                .fetch(JooqAssistantRepository::mapAssistant);
    }

    @Override
    public Optional<Assistant> update(UUID userId, UUID assistantId, AssistantUpdate patch) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        DomainPreconditions.requireNonNull(patch, "patch");

        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        UpdateSetMoreStep<AssistantsRecord> step = dsl.update(ASSISTANTS)
                .set(ASSISTANTS.UPDATED_AT, now);
        if (patch.name() != null && !patch.name().isBlank()) {
            step = step.set(ASSISTANTS.NAME, patch.name().trim());
        }
        if (patch.clearAvatar()) {
            step = step.setNull(ASSISTANTS.AVATAR_ASSET_ID);
        } else if (patch.avatarAssetId() != null) {
            step = step.set(ASSISTANTS.AVATAR_ASSET_ID, patch.avatarAssetId());
        }
        if (patch.bio() != null) {
            step = step.set(ASSISTANTS.BIO, patch.bio());
        }
        if (patch.systemPrompt() != null) {
            step = step.set(ASSISTANTS.SYSTEM_PROMPT, patch.systemPrompt());
        }
        if (patch.modelName() != null && !patch.modelName().isBlank()) {
            step = step.set(ASSISTANTS.MODEL_NAME, patch.modelName().trim());
        }
        if (patch.modelConfig() != null) {
            step = step.set(ASSISTANTS.MODEL_CONFIG, JooqSupport.toJsonb(patch.modelConfig()));
        }
        if (patch.toolConfig() != null) {
            step = step.set(ASSISTANTS.TOOL_CONFIG, JooqSupport.toJsonb(patch.toolConfig()));
        }
        if (patch.pinned() != null) {
            step = step.set(ASSISTANTS.PINNED, patch.pinned());
        }
        if (patch.archived() != null) {
            step = step.set(ASSISTANTS.ARCHIVED, patch.archived());
        }

        return step.where(ASSISTANTS.USER_ID.eq(userId)
                        .and(ASSISTANTS.ID.eq(assistantId))
                        .and(ASSISTANTS.DELETED_AT.isNull()))
                .returning()
                .fetchOptional(JooqAssistantRepository::mapAssistant);
    }

    @Override
    public boolean softDelete(UUID userId, UUID assistantId) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        return dsl.update(ASSISTANTS)
                .set(ASSISTANTS.DELETED_AT, now)
                .set(ASSISTANTS.UPDATED_AT, now)
                .where(ASSISTANTS.USER_ID.eq(userId)
                        .and(ASSISTANTS.ID.eq(assistantId))
                        .and(ASSISTANTS.DELETED_AT.isNull()))
                .execute() > 0;
    }

    @Override
    public AssistantMessage appendMessage(NewAssistantMessage message) {
        DomainPreconditions.requireNonNull(message, "message");
        return dsl.transactionResult(cfg -> {
            DSLContext tx = cfg.dsl();
            // Row-lock assistant first so concurrent client_msg_id retries serialize cleanly.
            AssistantsRecord assistant = tx.selectFrom(ASSISTANTS)
                    .where(ASSISTANTS.USER_ID.eq(message.userId())
                            .and(ASSISTANTS.ID.eq(message.assistantId()))
                            .and(ASSISTANTS.DELETED_AT.isNull()))
                    .forUpdate()
                    .fetchOptional()
                    .orElseThrow(() -> new IllegalStateException("assistant not found: " + message.assistantId()));

            if (message.clientMsgId() != null) {
                Optional<MessagesRecord> existing = tx.selectFrom(MESSAGES)
                        .where(MESSAGES.ASSISTANT_ID.eq(message.assistantId())
                                .and(MESSAGES.CLIENT_MSG_ID.eq(message.clientMsgId())))
                        .fetchOptional();
                if (existing.isPresent()) {
                    return mapMessage(existing.get());
                }
            }

            long nextSeq = assistant.getLastSeq() + 1L;
            boolean countsAsUnread = message.role() == MessageRole.ASSISTANT;
            int nextUnread = countsAsUnread ? assistant.getUnreadCount() + 1 : assistant.getUnreadCount();
            long nextReadSeq = message.role() == MessageRole.USER
                    ? Math.max(assistant.getLastReadSeq(), nextSeq)
                    : assistant.getLastReadSeq();
            if (message.role() == MessageRole.USER) {
                nextUnread = 0;
            }
            OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

            tx.update(ASSISTANTS)
                    .set(ASSISTANTS.LAST_SEQ, nextSeq)
                    .set(ASSISTANTS.LAST_READ_SEQ, nextReadSeq)
                    .set(ASSISTANTS.UNREAD_COUNT, nextUnread)
                    .set(ASSISTANTS.LAST_MESSAGE_AT, now)
                    .set(ASSISTANTS.UPDATED_AT, now)
                    .where(ASSISTANTS.ID.eq(message.assistantId()))
                    .execute();

            MessagesRecord inserted = tx.insertInto(MESSAGES)
                    .set(MESSAGES.ID, UuidV7.next())
                    .set(MESSAGES.USER_ID, message.userId())
                    .set(MESSAGES.ASSISTANT_ID, message.assistantId())
                    .set(MESSAGES.SEQ, nextSeq)
                    .set(MESSAGES.CLIENT_MSG_ID, message.clientMsgId())
                    .set(MESSAGES.ROLE, JooqSupport.wire(message.role()))
                    .set(MESSAGES.SENDER_TYPE, JooqSupport.wire(message.senderType()))
                    .set(MESSAGES.RUN_ID, message.runId())
                    .set(MESSAGES.TOOL_CALL_ID, message.toolCallId())
                    .set(MESSAGES.CONTENT_TEXT, message.contentText())
                    .set(MESSAGES.PARTS_JSON, JooqSupport.toJsonb(message.partsJson()))
                    .set(MESSAGES.REPLY_TO_SEQ, message.replyToSeq())
                    .set(MESSAGES.CREATED_AT, now)
                    .set(MESSAGES.UPDATED_AT, now)
                    .returning()
                    .fetchSingle();
            return mapMessage(inserted);
        });
    }

    @Override
    public Optional<AssistantMessage> attachMessageRunId(UUID messageId, UUID runId) {
        DomainPreconditions.requireNonNull(messageId, "messageId");
        DomainPreconditions.requireNonNull(runId, "runId");
        return dsl.update(MESSAGES)
                .set(MESSAGES.RUN_ID, runId)
                .set(MESSAGES.UPDATED_AT, OffsetDateTime.now(ZoneOffset.UTC))
                .where(MESSAGES.ID.eq(messageId))
                .returning()
                .fetchOptional(JooqAssistantRepository::mapMessage);
    }

    @Override
    public List<AssistantMessage> listMessagesAfterSeq(UUID userId, UUID assistantId, long afterSeq, int limit) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        DomainPreconditions.requirePositive(limit, "limit");
        return dsl.selectFrom(MESSAGES)
                .where(MESSAGES.USER_ID.eq(userId)
                        .and(MESSAGES.ASSISTANT_ID.eq(assistantId))
                        .and(MESSAGES.SEQ.gt(afterSeq)))
                .orderBy(MESSAGES.SEQ.asc())
                .limit(limit)
                .fetch(JooqAssistantRepository::mapMessage);
    }

    @Override
    public List<AssistantMessage> listMessagesBeforeSeq(UUID userId, UUID assistantId, long beforeSeq, int limit) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        DomainPreconditions.requirePositive(limit, "limit");
        List<AssistantMessage> desc = new ArrayList<>(dsl.selectFrom(MESSAGES)
                .where(MESSAGES.USER_ID.eq(userId)
                        .and(MESSAGES.ASSISTANT_ID.eq(assistantId))
                        .and(MESSAGES.SEQ.lt(beforeSeq)))
                .orderBy(MESSAGES.SEQ.desc())
                .limit(limit)
                .fetch(JooqAssistantRepository::mapMessage));
        Collections.reverse(desc);
        return List.copyOf(desc);
    }

    @Override
    public Optional<Assistant> markRead(UUID userId, UUID assistantId, long lastReadSeq) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        DomainPreconditions.requireNonNegative(lastReadSeq, "lastReadSeq");
        return dsl.transactionResult(cfg -> {
            DSLContext tx = cfg.dsl();
            Optional<AssistantsRecord> found = tx.selectFrom(ASSISTANTS)
                    .where(ASSISTANTS.USER_ID.eq(userId)
                            .and(ASSISTANTS.ID.eq(assistantId))
                            .and(ASSISTANTS.DELETED_AT.isNull()))
                    .forUpdate()
                    .fetchOptional();
            if (found.isEmpty()) {
                return Optional.empty();
            }
            AssistantsRecord current = found.get();
            long boundedReadSeq = Math.min(current.getLastSeq(), Math.max(current.getLastReadSeq(), lastReadSeq));
            int remainingUnread = tx.fetchCount(MESSAGES,
                    MESSAGES.ASSISTANT_ID.eq(assistantId)
                            .and(MESSAGES.SEQ.gt(boundedReadSeq))
                            .and(MESSAGES.ROLE.eq(MessageRole.ASSISTANT.wireValue())));

            AssistantsRecord updated = tx.update(ASSISTANTS)
                    .set(ASSISTANTS.LAST_READ_SEQ, boundedReadSeq)
                    .set(ASSISTANTS.UNREAD_COUNT, remainingUnread)
                    .set(ASSISTANTS.UPDATED_AT, OffsetDateTime.now(ZoneOffset.UTC))
                    .where(ASSISTANTS.ID.eq(assistantId))
                    .returning()
                    .fetchSingle();
            return Optional.of(mapAssistant(updated));
        });
    }

    @Override
    public boolean advanceEpoch(UUID userId, UUID assistantId, int expectedEpoch, int newEpoch) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        DomainPreconditions.requirePositive(expectedEpoch, "expectedEpoch");
        if (newEpoch <= expectedEpoch) {
            throw new IllegalArgumentException("newEpoch must be > expectedEpoch");
        }
        return dsl.update(ASSISTANTS)
                .set(ASSISTANTS.CURRENT_EPOCH, newEpoch)
                .set(ASSISTANTS.UPDATED_AT, OffsetDateTime.now(ZoneOffset.UTC))
                .where(ASSISTANTS.USER_ID.eq(userId)
                        .and(ASSISTANTS.ID.eq(assistantId))
                        .and(ASSISTANTS.CURRENT_EPOCH.eq(expectedEpoch))
                        .and(ASSISTANTS.DELETED_AT.isNull()))
                .execute() > 0;
    }

    @Override
    public long incrementCoreMemoryRev(UUID userId, UUID assistantId) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        return dsl.update(ASSISTANTS)
                .set(ASSISTANTS.CORE_MEMORY_REV, DSL.coalesce(ASSISTANTS.CORE_MEMORY_REV, 0L).plus(1L))
                .set(ASSISTANTS.UPDATED_AT, OffsetDateTime.now(ZoneOffset.UTC))
                .where(ASSISTANTS.USER_ID.eq(userId)
                        .and(ASSISTANTS.ID.eq(assistantId))
                        .and(ASSISTANTS.DELETED_AT.isNull()))
                .returningResult(ASSISTANTS.CORE_MEMORY_REV)
                .fetchOptional(r -> r.value1())
                .orElseThrow(() -> new IllegalStateException("assistant not found: " + assistantId));
    }

    private static Assistant mapAssistant(AssistantsRecord r) {
        return new Assistant(
                r.getId(),
                r.getUserId(),
                r.getName(),
                r.getAvatarAssetId(),
                r.getBio(),
                r.getSystemPrompt(),
                r.getModelName(),
                JooqSupport.fromJsonb(r.getModelConfig(), JsonObject.EMPTY_OBJECT),
                JooqSupport.fromJsonb(r.getToolConfig(), JsonObject.EMPTY_OBJECT),
                r.getLastSeq(),
                r.getLastReadSeq(),
                r.getUnreadCount(),
                r.getCurrentEpoch(),
                r.getCoreMemoryRev(),
                Boolean.TRUE.equals(r.getPinned()),
                Boolean.TRUE.equals(r.getArchived()),
                JooqSupport.toInstant(r.getLastMessageAt()),
                JooqSupport.toInstant(r.getCreatedAt()),
                JooqSupport.toInstant(r.getUpdatedAt()));
    }

    private static AssistantMessage mapMessage(MessagesRecord r) {
        return new AssistantMessage(
                r.getId(),
                r.getUserId(),
                r.getAssistantId(),
                r.getSeq(),
                r.getClientMsgId(),
                JooqSupport.wire(MessageRole.class, r.getRole()),
                JooqSupport.wire(MessageSenderType.class, r.getSenderType()),
                r.getRunId(),
                r.getToolCallId(),
                r.getContentText(),
                JooqSupport.fromJsonb(r.getPartsJson(), JsonObject.EMPTY_ARRAY),
                r.getReplyToSeq(),
                JooqSupport.toInstant(r.getCreatedAt()),
                JooqSupport.toInstant(r.getUpdatedAt()));
    }
}
