package app.maltese.yuki.persistence;

import app.maltese.yuki.common.event.EventType;
import app.maltese.yuki.common.event.SchemaVersion;
import app.maltese.yuki.common.kafka.KafkaPartitionKeys;
import app.maltese.yuki.common.kafka.KafkaTopics;
import app.maltese.yuki.domain.account.NewUserAccount;
import app.maltese.yuki.domain.account.UserAccount;
import app.maltese.yuki.domain.agent.NewAgentRun;
import app.maltese.yuki.domain.agent.TriggerType;
import app.maltese.yuki.domain.assistant.Assistant;
import app.maltese.yuki.domain.assistant.AssistantMessage;
import app.maltese.yuki.domain.assistant.MessageRole;
import app.maltese.yuki.domain.assistant.MessageSenderType;
import app.maltese.yuki.domain.assistant.NewAssistant;
import app.maltese.yuki.domain.assistant.NewAssistantMessage;
import app.maltese.yuki.domain.outbox.OutboxEvent;
import app.maltese.yuki.domain.shared.RawJson;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static app.maltese.yuki.persistence.jooq.tables.OutboxEvents.OUTBOX_EVENTS;
import static org.assertj.core.api.Assertions.assertThat;

class AssistantMessageAndOutboxPersistenceTest {

    private static PostgresTestContainerSupport.IsolatedDatabase db;

    @BeforeAll
    static void setUp() {
        db = PostgresTestContainerSupport.openIsolatedDatabase("message_outbox");
    }

    @AfterAll
    static void tearDown() {
        if (db != null) {
            db.close();
        }
    }

    @Test
    void enforcesMessageIdempotencyUnreadTrackingAndZeroBloatOutbox() {
        JooqUserAccountRepository users = new JooqUserAccountRepository(db.dsl());
        JooqAssistantRepository assistants = new JooqAssistantRepository(db.dsl());
        JooqAgentRunRepository runs = new JooqAgentRunRepository(db.dsl());
        JooqOutboxRepository outbox = new JooqOutboxRepository(db.dsl());

        UserAccount user = users.create(new NewUserAccount(
                "Alice@Example.com", "alice", "bcrypt-hash", "Alice", "", RawJson.EMPTY_OBJECT));
        assertThat(users.findByEmail("alice@example.com")).isPresent();

        Assistant yuki = assistants.create(new NewAssistant(
                user.id(), "Yuki", null, "Personal agent", "You are Yuki.",
                "gpt-5.2", RawJson.EMPTY_OBJECT, RawJson.EMPTY_OBJECT));
        assertThat(assistants.listByUser(user.id(), false)).hasSize(1);

        AssistantMessage userMessage = assistants.appendMessage(new NewAssistantMessage(
                user.id(), yuki.id(), "client-msg-1", MessageRole.USER, MessageSenderType.USER,
                null, null, "Help me plan this week.", RawJson.EMPTY_ARRAY, null));
        UUID runId = UUID.randomUUID();
        runs.create(new NewAgentRun(
                runId, user.id(), yuki.id(), runId, null, 0, "main",
                "assistant-loop:" + user.id() + ":" + yuki.id(), TriggerType.USER_MESSAGE));
        AssistantMessage attached = assistants.attachMessageRunId(userMessage.id(), runId).orElseThrow();
        assertThat(attached.runId()).isEqualTo(runId);

        AssistantMessage duplicateRetry = assistants.appendMessage(new NewAssistantMessage(
                user.id(), yuki.id(), "client-msg-1", MessageRole.USER, MessageSenderType.USER,
                null, null, "Help me plan this week.", RawJson.EMPTY_ARRAY, null));
        assertThat(duplicateRetry.id()).isEqualTo(userMessage.id());
        assertThat(duplicateRetry.seq()).isEqualTo(1L);
        assertThat(duplicateRetry.runId()).isEqualTo(runId);

        AssistantMessage reply = assistants.appendMessage(new NewAssistantMessage(
                user.id(), yuki.id(), null, MessageRole.ASSISTANT, MessageSenderType.SEND_MESSAGE_TOOL,
                null, null, "Sure, here is a plan.", RawJson.EMPTY_ARRAY, 1L));
        assertThat(reply.seq()).isEqualTo(2L);
        assertThat(reply.replyToSeq()).isEqualTo(1L);

        Assistant afterReply = assistants.findById(user.id(), yuki.id()).orElseThrow();
        assertThat(afterReply.lastSeq()).isEqualTo(2L);
        assertThat(afterReply.unreadCount()).isEqualTo(1);

        Assistant afterRead = assistants.markRead(user.id(), yuki.id(), 2L).orElseThrow();
        assertThat(afterRead.lastReadSeq()).isEqualTo(2L);
        assertThat(afterRead.unreadCount()).isZero();
        assertThat(assistants.listMessagesAfterSeq(user.id(), yuki.id(), 0L, 10)).hasSize(2);

        outbox.publish(new OutboxEvent(
                UUID.randomUUID(),
                KafkaTopics.AGGREGATE_ASSISTANT_DISPATCH,
                yuki.id().toString(),
                KafkaPartitionKeys.forAssistant(yuki.id()),
                EventType.ASSISTANT_MESSAGE_CREATED,
                SchemaVersion.V1,
                user.id(),
                "00-trace-1",
                "{\"message_id\":\"" + userMessage.id() + "\"}"));

        // Debezium same-tx INSERT + DELETE leaves 0 live rows in outbox_events.
        assertThat(db.dsl().fetchCount(OUTBOX_EVENTS)).isZero();
    }
}
