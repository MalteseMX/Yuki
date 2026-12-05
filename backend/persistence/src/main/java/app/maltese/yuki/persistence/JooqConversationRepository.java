package app.maltese.yuki.persistence;

import app.maltese.yuki.common.pagination.PageRequest;
import app.maltese.yuki.domain.conversation.Conversation;
import app.maltese.yuki.domain.conversation.ConversationRepository;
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

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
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
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(page, "page");
        Condition where = CONVERSATIONS.USER_ID.eq(userId).and(CONVERSATIONS.DELETED_AT.isNull());
        if (folderId != null) {
            where = where.and(CONVERSATIONS.FOLDER_ID.eq(folderId));
        }
        return dsl.selectFrom(CONVERSATIONS)
                .where(where)
                .orderBy(CONVERSATIONS.PINNED.desc(), CONVERSATIONS.UPDATED_AT.desc())
                .limit(page.limit())
                .offset(page.offset())
                .fetch(JooqConversationRepository::mapConversation);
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
