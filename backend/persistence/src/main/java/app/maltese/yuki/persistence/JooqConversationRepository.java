package app.maltese.yuki.persistence;

import app.maltese.yuki.common.pagination.PageRequest;
import app.maltese.yuki.domain.conversation.Conversation;
import app.maltese.yuki.domain.conversation.ConversationRepository;
import app.maltese.yuki.domain.conversation.ConversationUpdate;
import app.maltese.yuki.domain.conversation.Message;
import app.maltese.yuki.domain.conversation.MessageRole;
import app.maltese.yuki.domain.conversation.NewConversation;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.JsonObject;
import app.maltese.yuki.domain.shared.ReasoningEffort;
import app.maltese.yuki.persistence.jooq.tables.records.ConversationsRecord;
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

import static app.maltese.yuki.persistence.jooq.tables.Conversations.CONVERSATIONS;
import static app.maltese.yuki.persistence.jooq.tables.Messages.MESSAGES;

public final class JooqConversationRepository implements ConversationRepository {

    private final DSLContext dsl;

    public JooqConversationRepository(DSLContext dsl) {
        this.dsl = DomainPreconditions.requireNonNull(dsl, "dsl");
    }

    @Override
    public Conversation create(NewConversation conversation) {
        DomainPreconditions.requireNonNull(conversation, "conversation");
        ConversationsRecord record = dsl.insertInto(CONVERSATIONS)
                .set(CONVERSATIONS.USER_ID, conversation.userId())
                .set(CONVERSATIONS.FOLDER_ID, conversation.folderId())
                .set(CONVERSATIONS.TITLE, conversation.title())
                .set(CONVERSATIONS.DEFAULT_AGENT_PROFILE_ID, conversation.defaultAgentProfileId())
                .set(CONVERSATIONS.MODEL_NAME, conversation.modelName())
                .set(CONVERSATIONS.REASONING_EFFORT, JooqSupport.wire(conversation.reasoningEffort()))
                .set(CONVERSATIONS.MODEL_CONFIG, JooqSupport.toJsonb(conversation.modelConfig()))
                .returning()
                .fetchSingle();
        return mapConversation(record);
    }

    @Override
    public Optional<Conversation> findById(UUID userId, UUID conversationId) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(conversationId, "conversationId");
        return dsl.selectFrom(CONVERSATIONS)
                .where(CONVERSATIONS.USER_ID.eq(userId)
                        .and(CONVERSATIONS.ID.eq(conversationId))
                        .and(CONVERSATIONS.DELETED_AT.isNull()))
                .fetchOptional(JooqConversationRepository::mapConversation);
    }

    @Override
    public List<Conversation> listRecent(UUID userId, UUID folderId, PageRequest page) {
        return listRecent(userId, folderId, null, Boolean.FALSE, page);
    }

    @Override
    public List<Conversation> listRecent(UUID userId, UUID folderId, String query, Boolean archived, PageRequest page) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(page, "page");
        Condition where = CONVERSATIONS.USER_ID.eq(userId).and(CONVERSATIONS.DELETED_AT.isNull());
        if (folderId != null) {
            where = where.and(CONVERSATIONS.FOLDER_ID.eq(folderId));
        }
        if (query != null && !query.isBlank()) {
            String pattern = "%" + query.trim() + "%";
            where = where.and(CONVERSATIONS.TITLE.likeIgnoreCase(pattern));
        }
        if (Boolean.TRUE.equals(archived)) {
            where = where.and(CONVERSATIONS.ARCHIVED_AT.isNotNull());
        } else if (Boolean.FALSE.equals(archived)) {
            where = where.and(CONVERSATIONS.ARCHIVED_AT.isNull());
        }
        return dsl.selectFrom(CONVERSATIONS)
                .where(where)
                .orderBy(CONVERSATIONS.PINNED.desc(), CONVERSATIONS.UPDATED_AT.desc())
                .limit(page.limit())
                .offset(page.offset())
                .fetch(JooqConversationRepository::mapConversation);
    }

    @Override
    public Optional<Conversation> update(UUID userId, UUID conversationId, ConversationUpdate patch) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(conversationId, "conversationId");
        DomainPreconditions.requireNonNull(patch, "patch");

        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        UpdateSetMoreStep<ConversationsRecord> step = dsl.update(CONVERSATIONS)
                .set(CONVERSATIONS.UPDATED_AT, now);
        if (patch.clearFolder()) {
            step = step.setNull(CONVERSATIONS.FOLDER_ID);
        } else if (patch.folderId() != null) {
            step = step.set(CONVERSATIONS.FOLDER_ID, patch.folderId());
        }
        if (patch.title() != null && !patch.title().isBlank()) {
            step = step.set(CONVERSATIONS.TITLE, patch.title().trim());
        }
        if (patch.modelName() != null && !patch.modelName().isBlank()) {
            step = step.set(CONVERSATIONS.MODEL_NAME, patch.modelName().trim());
        }
        if (patch.reasoningEffort() != null) {
            step = step.set(CONVERSATIONS.REASONING_EFFORT, JooqSupport.wire(patch.reasoningEffort()));
        }
        if (patch.pinned() != null) {
            step = step.set(CONVERSATIONS.PINNED, patch.pinned());
        }
        if (patch.archived() != null) {
            step = patch.archived()
                    ? step.set(CONVERSATIONS.ARCHIVED_AT, now)
                    : step.setNull(CONVERSATIONS.ARCHIVED_AT);
        }

        return step.where(CONVERSATIONS.USER_ID.eq(userId)
                        .and(CONVERSATIONS.ID.eq(conversationId))
                        .and(CONVERSATIONS.DELETED_AT.isNull()))
                .returning()
                .fetchOptional(JooqConversationRepository::mapConversation);
    }

    @Override
    public boolean softDelete(UUID userId, UUID conversationId) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(conversationId, "conversationId");
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        int updated = dsl.update(CONVERSATIONS)
                .set(CONVERSATIONS.DELETED_AT, now)
                .set(CONVERSATIONS.UPDATED_AT, now)
                .where(CONVERSATIONS.USER_ID.eq(userId)
                        .and(CONVERSATIONS.ID.eq(conversationId))
                        .and(CONVERSATIONS.DELETED_AT.isNull()))
                .execute();
        return updated > 0;
    }

    @Override
    public Message appendMessage(
            UUID userId,
            UUID conversationId,
            UUID runId,
            MessageRole role,
            String contentText,
            String partsJson) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(conversationId, "conversationId");
        DomainPreconditions.requireNonNull(role, "role");

        return dsl.transactionResult(cfg -> {
            DSLContext tx = cfg.dsl();
            OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
            Long nextSeq = tx.update(CONVERSATIONS)
                    .set(CONVERSATIONS.LAST_SEQ, CONVERSATIONS.LAST_SEQ.plus(1L))
                    .set(CONVERSATIONS.UPDATED_AT, now)
                    .where(CONVERSATIONS.USER_ID.eq(userId)
                            .and(CONVERSATIONS.ID.eq(conversationId))
                            .and(CONVERSATIONS.DELETED_AT.isNull()))
                    .returningResult(CONVERSATIONS.LAST_SEQ)
                    .fetchOptional(r -> r.value1())
                    .orElseThrow(() -> new IllegalStateException("conversation not found: " + conversationId));

            MessagesRecord inserted = tx.insertInto(MESSAGES)
                    .set(MESSAGES.USER_ID, userId)
                    .set(MESSAGES.CONVERSATION_ID, conversationId)
                    .set(MESSAGES.RUN_ID, runId)
                    .set(MESSAGES.SEQ, nextSeq)
                    .set(MESSAGES.ROLE, JooqSupport.wire(role))
                    .set(MESSAGES.CONTENT_TEXT, contentText == null ? "" : contentText)
                    .set(MESSAGES.PARTS_JSON, JooqSupport.toJsonb(partsJson, "[]"))
                    .returning()
                    .fetchSingle();
            return mapMessage(inserted);
        });
    }

    @Override
    public List<Message> listMessages(UUID userId, UUID conversationId, long afterSeq, int limit) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(conversationId, "conversationId");
        DomainPreconditions.requirePositive(limit, "limit");
        return dsl.selectFrom(MESSAGES)
                .where(MESSAGES.USER_ID.eq(userId)
                        .and(MESSAGES.CONVERSATION_ID.eq(conversationId))
                        .and(MESSAGES.SEQ.gt(afterSeq)))
                .orderBy(MESSAGES.SEQ.asc())
                .limit(limit)
                .fetch(JooqConversationRepository::mapMessage);
    }

    @Override
    public List<Message> listMessagesBefore(UUID userId, UUID conversationId, long beforeSeq, int limit) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(conversationId, "conversationId");
        DomainPreconditions.requirePositive(limit, "limit");
        List<Message> desc = new ArrayList<>(dsl.selectFrom(MESSAGES)
                .where(MESSAGES.USER_ID.eq(userId)
                        .and(MESSAGES.CONVERSATION_ID.eq(conversationId))
                        .and(MESSAGES.SEQ.lt(beforeSeq)))
                .orderBy(MESSAGES.SEQ.desc())
                .limit(limit)
                .fetch(JooqConversationRepository::mapMessage));
        Collections.reverse(desc);
        return List.copyOf(desc);
    }

    @Override
    public boolean advanceEpoch(UUID userId, UUID conversationId, int expectedEpoch, int newEpoch) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(conversationId, "conversationId");
        DomainPreconditions.requirePositive(expectedEpoch, "expectedEpoch");
        if (newEpoch <= expectedEpoch) {
            throw new IllegalArgumentException("newEpoch must be > expectedEpoch");
        }
        int updated = dsl.update(CONVERSATIONS)
                .set(CONVERSATIONS.CURRENT_EPOCH, newEpoch)
                .set(CONVERSATIONS.UPDATED_AT, OffsetDateTime.now(ZoneOffset.UTC))
                .where(CONVERSATIONS.USER_ID.eq(userId)
                        .and(CONVERSATIONS.ID.eq(conversationId))
                        .and(CONVERSATIONS.CURRENT_EPOCH.eq(expectedEpoch))
                        .and(CONVERSATIONS.DELETED_AT.isNull()))
                .execute();
        return updated > 0;
    }

    @Override
    public void updateLastInjectedCoreRev(UUID userId, UUID conversationId, long coreRev) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(conversationId, "conversationId");
        DomainPreconditions.requireNonNegative(coreRev, "coreRev");
        dsl.update(CONVERSATIONS)
                .set(CONVERSATIONS.LAST_INJECTED_CORE_REV,
                        DSL.greatest(CONVERSATIONS.LAST_INJECTED_CORE_REV, DSL.inline(coreRev)))
                .set(CONVERSATIONS.UPDATED_AT, OffsetDateTime.now(ZoneOffset.UTC))
                .where(CONVERSATIONS.USER_ID.eq(userId)
                        .and(CONVERSATIONS.ID.eq(conversationId))
                        .and(CONVERSATIONS.DELETED_AT.isNull()))
                .execute();
    }

    private static Conversation mapConversation(ConversationsRecord r) {
        return new Conversation(
                r.getId(),
                r.getUserId(),
                r.getFolderId(),
                r.getTitle(),
                r.getDefaultAgentProfileId(),
                r.getModelName(),
                JooqSupport.wire(ReasoningEffort.class, r.getReasoningEffort()),
                JooqSupport.fromJsonb(r.getModelConfig(), JsonObject.EMPTY_OBJECT),
                r.getCurrentEpoch(),
                r.getLastInjectedCoreRev(),
                r.getLastSeq(),
                Boolean.TRUE.equals(r.getPinned()),
                JooqSupport.toInstant(r.getArchivedAt()),
                JooqSupport.toInstant(r.getCreatedAt()),
                JooqSupport.toInstant(r.getUpdatedAt()));
    }

    private static Message mapMessage(MessagesRecord r) {
        return new Message(
                r.getId(),
                r.getUserId(),
                r.getConversationId(),
                r.getRunId(),
                r.getSeq(),
                JooqSupport.wire(MessageRole.class, r.getRole()),
                r.getContentText(),
                JooqSupport.fromJsonb(r.getPartsJson(), JsonObject.EMPTY_ARRAY),
                JooqSupport.toInstant(r.getCreatedAt()));
    }
}
