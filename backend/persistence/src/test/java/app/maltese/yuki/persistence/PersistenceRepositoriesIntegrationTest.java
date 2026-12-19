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
import app.maltese.yuki.domain.billing.CreditAccount;
import app.maltese.yuki.domain.billing.CreditLedgerEntry;
import app.maltese.yuki.domain.billing.CreditLedgerKind;
import app.maltese.yuki.domain.billing.CreditReservation;
import app.maltese.yuki.domain.billing.CreditSourceType;
import app.maltese.yuki.domain.billing.ReservationStatus;
import app.maltese.yuki.domain.media.MediaAsset;
import app.maltese.yuki.domain.media.MediaUploadStatus;
import app.maltese.yuki.domain.media.NewMediaAsset;
import app.maltese.yuki.domain.outbox.OutboxEvent;
import app.maltese.yuki.domain.shared.JsonObject;
import app.maltese.yuki.domain.shared.Money;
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
    static final PostgreSQLContainer<?> POSTGRES = PostgresTestContainerSupport.newContainer()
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
    void assistantMessagesIdempotencyUnreadAndDebeziumZeroBloatOutboxWorkEndToEnd() {
        JooqUserAccountRepository users = new JooqUserAccountRepository(dsl);
        JooqAssistantRepository assistants = new JooqAssistantRepository(dsl);
        JooqAgentRunRepository runs = new JooqAgentRunRepository(dsl);
        JooqOutboxRepository outbox = new JooqOutboxRepository(dsl);

        UserAccount user = users.create(new NewUserAccount(
                "Alice@Example.com", "alice", "bcrypt-hash", "Alice", "", JsonObject.EMPTY_OBJECT));
        assertThat(users.findByEmail("alice@example.com")).isPresent();

        Assistant yuki = assistants.create(new NewAssistant(
                user.id(), "Yuki", null, "Personal agent", "You are Yuki.",
                "gpt-5.2", JsonObject.EMPTY_OBJECT, JsonObject.EMPTY_OBJECT));
        assertThat(assistants.listByUser(user.id(), false)).hasSize(1);

        AssistantMessage m1 = assistants.appendMessage(new NewAssistantMessage(
                user.id(), yuki.id(), "client-msg-1", MessageRole.USER, MessageSenderType.USER,
                null, null, "Help me plan this week.", JsonObject.EMPTY_ARRAY, null));
        UUID runId = UUID.randomUUID();
        runs.create(new NewAgentRun(
                runId, user.id(), yuki.id(), runId, null, 0, "main",
                "assistant-loop:" + user.id() + ":" + yuki.id(), TriggerType.USER_MESSAGE));
        AssistantMessage m1Attached = assistants.attachMessageRunId(m1.id(), runId).orElseThrow();
        assertThat(m1Attached.runId()).isEqualTo(runId);

        AssistantMessage m1Retry = assistants.appendMessage(new NewAssistantMessage(
                user.id(), yuki.id(), "client-msg-1", MessageRole.USER, MessageSenderType.USER,
                null, null, "Help me plan this week.", JsonObject.EMPTY_ARRAY, null));
        assertThat(m1Retry.id()).isEqualTo(m1.id());
        assertThat(m1Retry.seq()).isEqualTo(1L);
        assertThat(m1Retry.runId()).isEqualTo(runId);

        AssistantMessage m2 = assistants.appendMessage(new NewAssistantMessage(
                user.id(), yuki.id(), null, MessageRole.ASSISTANT, MessageSenderType.SEND_MESSAGE_TOOL,
                null, null, "Sure, here is a plan.", JsonObject.EMPTY_ARRAY, 1L));
        assertThat(m2.seq()).isEqualTo(2L);
        assertThat(m2.replyToSeq()).isEqualTo(1L);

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
                "{\"message_id\":\"" + m1.id() + "\"}"));

        // Debezium same-tx INSERT + DELETE leaves 0 live rows in outbox_events.
        int liveRows = dsl.fetchCount(OUTBOX_EVENTS);
        assertThat(liveRows).isZero();
    }

    @Test
    void workspaceNodeRepositoryIsolatesPerAssistantAndEnforcesEtagOptimisticLock() {
        JooqUserAccountRepository users = new JooqUserAccountRepository(dsl);
        JooqAssistantRepository assistants = new JooqAssistantRepository(dsl);
        JooqWorkspaceNodeRepository nodes = new JooqWorkspaceNodeRepository(dsl);

        UserAccount user = users.create(new NewUserAccount(
                "ws@example.com", "wsuser", "hash", "WS", "", JsonObject.EMPTY_OBJECT));
        Assistant a1 = assistants.create(new NewAssistant(
                user.id(), "Coder", null, "", "", "gpt-5.2", JsonObject.EMPTY_OBJECT, JsonObject.EMPTY_OBJECT));
        Assistant a2 = assistants.create(new NewAssistant(
                user.id(), "Planner", null, "", "", "gpt-5.2", JsonObject.EMPTY_OBJECT, JsonObject.EMPTY_OBJECT));

        nodes.upsertDirectory(user.id(), a1.id(), "research-notes");
        WorkspaceNode v1 = nodes.upsertFile(
                user.id(), a1.id(), "research-notes/plan.md", "text/markdown", 12,
                "etag-1", null, "ws/a1/plan-v1.md", "# V1");
        assertThat(v1.version()).isEqualTo(1L);
        assertThat(nodes.findActiveByPath(user.id(), a2.id(), "research-notes/plan.md")).isEmpty();

        assertThatThrownBy(() -> nodes.upsertFile(
                user.id(), a1.id(), "research-notes/plan.md", "text/markdown", 20,
                "etag-2", "wrong-etag", "ws/a1/plan-v2.md", "# V2"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("etag mismatch");

        WorkspaceNode v2 = nodes.upsertFile(
                user.id(), a1.id(), "research-notes/plan.md", "text/markdown", 20,
                "etag-2", "etag-1", "ws/a1/plan-v2.md", "# V2");
        assertThat(v2.version()).isEqualTo(2L);
        assertThat(nodes.listChildren(user.id(), a1.id(), "research-notes")).hasSize(1);

        int deleted = nodes.softDeleteSubtree(user.id(), a1.id(), "research-notes");
        assertThat(deleted).isEqualTo(2);
        assertThat(nodes.findActiveByPath(user.id(), a1.id(), "research-notes/plan.md")).isEmpty();
    }

    @Test
    void creditTccPreventsConcurrentOverdraftAndHandlesSettleReleaseAndExpiry() throws Exception {
        JooqUserAccountRepository users = new JooqUserAccountRepository(dsl);
        JooqAssistantRepository assistants = new JooqAssistantRepository(dsl);
        JooqCreditRepository credits = new JooqCreditRepository(dsl);

        UserAccount user = users.create(new NewUserAccount(
                "billing@example.com", "billinguser", "hash", "Billing", "", JsonObject.EMPTY_OBJECT));
        Assistant assistant = assistants.create(new NewAssistant(
                user.id(), "Yuki", null, "", "", "gpt-5.2", JsonObject.EMPTY_OBJECT, JsonObject.EMPTY_OBJECT));

        // Grant $1.00 = 1,000,000 micros.
        CreditAccount toppedUp = credits.adjust(
                user.id(), null, "topup-1", CreditLedgerKind.GRANT, CreditSourceType.ADJUSTMENT,
                "signup_grant", "Welcome grant", Money.ofUsd(1), "[]");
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
                                user.id(), assistant.id(), "res-race-" + idx, null,
                                CreditSourceType.LLM, Money.ofMicros(200_000L), expiresAt);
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
                created.get(0).id(), "settle-0", CreditSourceType.LLM, "gpt-5.2",
                "assistant_turn", true, Money.ofMicros(50_000L), "[]");
        assertThat(settled.status()).isEqualTo(ReservationStatus.SETTLED);
        assertThat(settled.settled().micros()).isEqualTo(50_000L);

        // Release second reservation completely.
        CreditReservation released = credits.release(created.get(1).id());
        assertThat(released.status()).isEqualTo(ReservationStatus.RELEASED);

        CreditAccount afterSettleAndRelease = credits.findAccount(user.id()).orElseThrow();
        assertThat(afterSettleAndRelease.balance().micros()).isEqualTo(950_000L);
        assertThat(afterSettleAndRelease.reserved().micros()).isEqualTo(600_000L);
        assertThat(afterSettleAndRelease.available().micros()).isEqualTo(350_000L);

        List<CreditLedgerEntry> ledger = credits.listLedger(user.id(), null, null, 20);
        assertThat(ledger).hasSize(2);
        assertThat(ledger.get(0).kind()).isEqualTo(CreditLedgerKind.USAGE);
        assertThat(ledger.get(0).delta().micros()).isEqualTo(-50_000L);

        // Expire remaining 3 reservations by passing a future clock.
        int expired = credits.releaseExpiredReservations(Instant.now().plusSeconds(600), 10);
        assertThat(expired).isEqualTo(3);
        CreditAccount finalAccount = credits.findAccount(user.id()).orElseThrow();
        assertThat(finalAccount.reserved().micros()).isZero();
        assertThat(finalAccount.available().micros()).isEqualTo(950_000L);
    }

    @Test
    void mediaAssetsMultipartLifecycleAndUserIsolationWork() {
        JooqUserAccountRepository users = new JooqUserAccountRepository(dsl);
        JooqMediaAssetRepository media = new JooqMediaAssetRepository(dsl);

        UserAccount owner = users.create(new NewUserAccount(
                "media-owner@example.com", "mediaowner", "hash", "Owner", "", JsonObject.EMPTY_OBJECT));
        UserAccount other = users.create(new NewUserAccount(
                "media-other@example.com", "mediaother", "hash", "Other", "", JsonObject.EMPTY_OBJECT));

        UUID assetId = UUID.randomUUID();
        MediaAsset created = media.create(new NewMediaAsset(
                assetId, owner.id(), "media/" + owner.id() + "/" + assetId + "/photo.png",
                "upload-123", 5 * 1024 * 1024, "image/png", "photo.png", 12_345L));
        assertThat(created.uploadStatus()).isEqualTo(MediaUploadStatus.PENDING);
        assertThat(created.uploadId()).isEqualTo("upload-123");
        assertThat(created.partBytes()).isEqualTo(5 * 1024 * 1024);

        // Other user cannot see or mutate owner's media asset.
        assertThat(media.findById(other.id(), assetId)).isEmpty();
        assertThat(media.markUploaded(other.id(), assetId, 12_345L, "")).isEmpty();

        // Owner completes upload -> status transitions pending -> uploaded and upload_id is cleared.
        MediaAsset uploaded = media.markUploaded(owner.id(), assetId, 12_345L, "sha256-abc").orElseThrow();
        assertThat(uploaded.uploadStatus()).isEqualTo(MediaUploadStatus.UPLOADED);
        assertThat(uploaded.uploadId()).isEmpty();
        assertThat(uploaded.sha256()).isEqualTo("sha256-abc");

        // Second completion/abort on already uploaded asset returns empty (idempotency guard).
        assertThat(media.markFailed(owner.id(), assetId)).isEmpty();

        // Aborting a pending upload marks it failed.
        UUID abortedId = UUID.randomUUID();
        media.create(new NewMediaAsset(
                abortedId, owner.id(), "media/" + owner.id() + "/" + abortedId + "/doc.pdf",
                "upload-456", 5 * 1024 * 1024, "application/pdf", "doc.pdf", 1024L));
        MediaAsset failed = media.markFailed(owner.id(), abortedId).orElseThrow();
        assertThat(failed.uploadStatus()).isEqualTo(MediaUploadStatus.FAILED);
    }
}
