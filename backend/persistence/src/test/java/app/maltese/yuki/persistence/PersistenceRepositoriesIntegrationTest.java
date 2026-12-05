package app.maltese.yuki.persistence;

import app.maltese.yuki.common.event.EventType;
import app.maltese.yuki.common.event.SchemaVersion;
import app.maltese.yuki.common.kafka.KafkaPartitionKeys;
import app.maltese.yuki.common.kafka.KafkaTopics;
import app.maltese.yuki.common.pagination.PageRequest;
import app.maltese.yuki.domain.account.NewUserAccount;
import app.maltese.yuki.domain.account.UserAccount;
import app.maltese.yuki.domain.billing.CreditAccount;
import app.maltese.yuki.domain.billing.CreditReservation;
import app.maltese.yuki.domain.billing.ReservationStatus;
import app.maltese.yuki.domain.conversation.Conversation;
import app.maltese.yuki.domain.conversation.Message;
import app.maltese.yuki.domain.conversation.MessageRole;
import app.maltese.yuki.domain.conversation.NewConversation;
import app.maltese.yuki.domain.outbox.OutboxEvent;
import app.maltese.yuki.domain.shared.JsonObject;
import app.maltese.yuki.domain.shared.Money;
import app.maltese.yuki.domain.shared.ReasoningEffort;
import app.maltese.yuki.domain.workspace.WorkspaceNode;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.flywaydb.core.Flyway;
import org.jooq.DSLContext;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static app.maltese.yuki.persistence.jooq.tables.OutboxEvents.OUTBOX_EVENTS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class PersistenceRepositoriesIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17")
            .withDatabaseName("yuki")
            .withUsername("yuki")
            .withPassword("yukipassword");

    private static HikariDataSource dataSource;
    private static DSLContext dsl;

    @BeforeAll
    static void initDb() {
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(POSTGRES.getJdbcUrl());
        config.setUsername(POSTGRES.getUsername());
        config.setPassword(POSTGRES.getPassword());
        config.setMaximumPoolSize(20);
        dataSource = new HikariDataSource(config);

        Flyway.configure()
                .dataSource(dataSource)
                .locations("classpath:db/migration")
                .load()
                .migrate();

        dsl = DSL.using(dataSource, SQLDialect.POSTGRES);
    }

    @AfterAll
    static void closeDb() {
        if (dataSource != null) {
            dataSource.close();
        }
    }

    @Test
    void userConversationAndDebeziumZeroBloatOutboxWorkEndToEnd() {
        JooqUserAccountRepository users = new JooqUserAccountRepository(dsl);
        JooqConversationRepository conversations = new JooqConversationRepository(dsl);
        JooqOutboxRepository outbox = new JooqOutboxRepository(dsl);

        UserAccount user = users.create(new NewUserAccount(
                "Alice@Example.com", "bcrypt-hash", "Alice", "Asia/Shanghai"));
        assertThat(users.findByEmail("alice@example.com")).isPresent();

        Conversation conv = conversations.create(new NewConversation(
                user.id(), null, "Weekly Plan", null, "gpt-5.2", ReasoningEffort.HIGH, JsonObject.EMPTY_OBJECT));
        assertThat(conversations.listRecent(user.id(), null, PageRequest.firstPage())).hasSize(1);

        Message m1 = conversations.appendMessage(
                user.id(), conv.id(), null, MessageRole.USER, "Help me plan this week.", "[]");
        Message m2 = conversations.appendMessage(
                user.id(), conv.id(), null, MessageRole.ASSISTANT, "Sure, here is a plan.", "[]");
        assertThat(m1.seq()).isEqualTo(1L);
        assertThat(m2.seq()).isEqualTo(2L);
        assertThat(conversations.listMessages(user.id(), conv.id(), 0L, 10)).hasSize(2);

        outbox.publish(new OutboxEvent(
                UUID.randomUUID(),
                KafkaTopics.AGGREGATE_CONVERSATION_DISPATCH,
                conv.id().toString(),
                KafkaPartitionKeys.forConversation(conv.id()),
                EventType.CONVERSATION_MESSAGE_CREATED,
                SchemaVersion.V1,
                user.id(),
                "00-trace-1",
                "{\"message_id\":\"" + m1.id() + "\"}"));

        // Debezium same-tx INSERT + DELETE leaves 0 live rows in outbox_events.
        int liveRows = dsl.fetchCount(OUTBOX_EVENTS);
        assertThat(liveRows).isZero();
    }

    @Test
    void workspaceNodeRepositoryEnforcesEtagOptimisticLockAndSubtreeDelete() {
        JooqUserAccountRepository users = new JooqUserAccountRepository(dsl);
        JooqWorkspaceNodeRepository nodes = new JooqWorkspaceNodeRepository(dsl);
        UserAccount user = users.create(new NewUserAccount(
                "ws@example.com", "hash", "WS", "UTC"));

        nodes.upsertDirectory(user.id(), "research-notes");
        WorkspaceNode v1 = nodes.upsertFile(
                user.id(), "research-notes/plan.md", "text/markdown", 12,
                "etag-1", null, "ws/plan-v1.md", "# V1");
        assertThat(v1.version()).isEqualTo(1L);

        assertThatThrownBy(() -> nodes.upsertFile(
                user.id(), "research-notes/plan.md", "text/markdown", 20,
                "etag-2", "wrong-etag", "ws/plan-v2.md", "# V2"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("etag mismatch");

        WorkspaceNode v2 = nodes.upsertFile(
                user.id(), "research-notes/plan.md", "text/markdown", 20,
                "etag-2", "etag-1", "ws/plan-v2.md", "# V2");
        assertThat(v2.version()).isEqualTo(2L);
        assertThat(nodes.listChildren(user.id(), "research-notes")).hasSize(1);

        int deleted = nodes.softDeleteSubtree(user.id(), "research-notes");
        assertThat(deleted).isEqualTo(2);
        assertThat(nodes.findActiveByPath(user.id(), "research-notes/plan.md")).isEmpty();
    }

    @Test
    void creditTccPreventsConcurrentOverdraftAndHandlesSettleReleaseAndExpiry() throws Exception {
        JooqUserAccountRepository users = new JooqUserAccountRepository(dsl);
        JooqCreditRepository credits = new JooqCreditRepository(dsl);
        UserAccount user = users.create(new NewUserAccount(
                "billing@example.com", "hash", "Billing", "UTC"));

        // Top up $1.00 = 1,000,000 micros.
        CreditAccount toppedUp = credits.adjust(
                user.id(), "topup-1", "adjustment", "admin", Money.ofUsd(1), "{}");
        assertThat(toppedUp.balance().micros()).isEqualTo(1_000_000L);

        // 16 concurrent threads each try to reserve $0.20 (200,000 micros):
        // exactly 5 must succeed and 11 must fail with zero overdraft.
        int threads = 16;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        AtomicInteger succeeded = new AtomicInteger();
        AtomicInteger rejected = new AtomicInteger();
        List<CreditReservation> created = new ArrayList<>();
        try {
            List<Callable<CreditReservation>> tasks = new ArrayList<>();
            Instant expiresAt = Instant.now().plusSeconds(300);
            for (int i = 0; i < threads; i++) {
                final int idx = i;
                tasks.add(() -> {
                    try {
                        CreditReservation r = credits.reserve(
                                user.id(), "res-race-" + idx, null, "chat", Money.ofMicros(200_000L), expiresAt);
                        succeeded.incrementAndGet();
                        return r;
                    } catch (IllegalStateException e) {
                        rejected.incrementAndGet();
                        return null;
                    }
                });
            }
            for (Future<CreditReservation> fut : pool.invokeAll(tasks)) {
                CreditReservation r = fut.get();
                if (r != null) {
                    created.add(r);
                }
            }
        } finally {
            pool.shutdown();
        }

        assertThat(succeeded.get()).isEqualTo(5);
        assertThat(rejected.get()).isEqualTo(11);
        CreditAccount afterRace = credits.findAccount(user.id()).orElseThrow();
        assertThat(afterRace.balance().micros()).isEqualTo(1_000_000L);
        assertThat(afterRace.reserved().micros()).isEqualTo(1_000_000L);
        assertThat(afterRace.available().micros()).isZero();

        // Settle first reservation for actual cost 50,000 micros (refunding 150,000 reserved).
        CreditReservation settled = credits.settle(
                created.get(0).id(), "settle-0", "llm", "chat", true, Money.ofMicros(50_000L), "{}");
        assertThat(settled.status()).isEqualTo(ReservationStatus.SETTLED);
        assertThat(settled.settled().micros()).isEqualTo(50_000L);

        // Release second reservation completely.
        CreditReservation released = credits.release(created.get(1).id());
        assertThat(released.status()).isEqualTo(ReservationStatus.RELEASED);

        CreditAccount afterSettleAndRelease = credits.findAccount(user.id()).orElseThrow();
        assertThat(afterSettleAndRelease.balance().micros()).isEqualTo(950_000L);
        assertThat(afterSettleAndRelease.reserved().micros()).isEqualTo(600_000L);
        assertThat(afterSettleAndRelease.available().micros()).isEqualTo(350_000L);

        // Expire remaining 3 reservations by passing a future clock.
        int expired = credits.releaseExpiredReservations(Instant.now().plusSeconds(600), 10);
        assertThat(expired).isEqualTo(3);
        CreditAccount finalAccount = credits.findAccount(user.id()).orElseThrow();
        assertThat(finalAccount.reserved().micros()).isZero();
        assertThat(finalAccount.available().micros()).isEqualTo(950_000L);
    }
}
