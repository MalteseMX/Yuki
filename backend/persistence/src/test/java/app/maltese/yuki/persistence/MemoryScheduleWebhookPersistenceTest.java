package app.maltese.yuki.persistence;

import app.maltese.yuki.domain.account.NewUserAccount;
import app.maltese.yuki.domain.account.UserAccount;
import app.maltese.yuki.domain.assistant.Assistant;
import app.maltese.yuki.domain.assistant.AssistantSchedule;
import app.maltese.yuki.domain.assistant.AssistantScheduleUpdate;
import app.maltese.yuki.domain.assistant.AssistantWebhook;
import app.maltese.yuki.domain.assistant.AssistantWebhookUpdate;
import app.maltese.yuki.domain.assistant.NewAssistant;
import app.maltese.yuki.domain.assistant.NewAssistantSchedule;
import app.maltese.yuki.domain.assistant.NewAssistantWebhook;
import app.maltese.yuki.domain.assistant.ScheduleType;
import app.maltese.yuki.domain.memory.CoreMemoryAuthor;
import app.maltese.yuki.domain.memory.CoreMemoryEntry;
import app.maltese.yuki.domain.memory.CoreMemoryRevision;
import app.maltese.yuki.domain.memory.CoreMemoryTree;
import app.maltese.yuki.domain.memory.EpisodicMemory;
import app.maltese.yuki.domain.memory.EpochSummary;
import app.maltese.yuki.domain.memory.EpochSummaryChunk;
import app.maltese.yuki.domain.memory.EpochSummaryStatus;
import app.maltese.yuki.domain.memory.NewEpisodicMemory;
import app.maltese.yuki.domain.memory.NewEpochSummaryChunk;
import app.maltese.yuki.domain.shared.JsonObject;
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
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
class MemoryScheduleWebhookPersistenceTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17")
            .withDatabaseName("yuki")
            .withUsername("yuki")
            .withPassword("yukipassword");

    private static HikariDataSource dataSource;
    private static DSLContext dsl;

    @BeforeAll
    static void initDb() {
        HikariConfig cfg = new HikariConfig();
        cfg.setJdbcUrl(POSTGRES.getJdbcUrl());
        cfg.setUsername(POSTGRES.getUsername());
        cfg.setPassword(POSTGRES.getPassword());
        dataSource = new HikariDataSource(cfg);
        Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate();
        dsl = DSL.using(dataSource, SQLDialect.POSTGRES);
    }

    @AfterAll
    static void closeDb() {
        if (dataSource != null) {
            dataSource.close();
        }
    }

    @Test
    void coreEpisodicSummaryMemoryAndScheduleWebhookRepositoriesWorkOnPg17() {
        JooqUserAccountRepository users = new JooqUserAccountRepository(dsl);
        JooqAssistantRepository assistants = new JooqAssistantRepository(dsl);
        JooqCoreMemoryRepository coreRepo = new JooqCoreMemoryRepository(dsl);
        JooqEpisodicMemoryRepository episodicRepo = new JooqEpisodicMemoryRepository(dsl);
        JooqEpochSummaryRepository summaryRepo = new JooqEpochSummaryRepository(dsl);
        JooqAssistantScheduleRepository scheduleRepo = new JooqAssistantScheduleRepository(dsl);
        JooqAssistantWebhookRepository webhookRepo = new JooqAssistantWebhookRepository(dsl);

        UserAccount user = users.create(new NewUserAccount(
                "mem@example.com", "memuser", "hash", "Mem User", "", JsonObject.EMPTY_OBJECT));
        Assistant a1 = assistants.create(new NewAssistant(
                user.id(), "Researcher", null, "Bio", "Prompt", "gpt-5.2",
                JsonObject.EMPTY_OBJECT, JsonObject.EMPTY_OBJECT));
        Assistant a2 = assistants.create(new NewAssistant(
                user.id(), "Planner", null, "Bio", "Prompt", "gpt-5.2",
                JsonObject.EMPTY_OBJECT, JsonObject.EMPTY_OBJECT));

        // 1. L1 Core Memory: upsert, revision tracking, assistant isolation, delete
        CoreMemoryEntry e1 = coreRepo.upsertEntry(
                user.id(), a1.id(), "preferences", "Preferences", "coffee",
                "Prefers pour-over light roast", CoreMemoryAuthor.MAIN_AGENT, null, 1);
        CoreMemoryEntry e2 = coreRepo.upsertEntry(
                user.id(), a1.id(), "preferences", "Preferences", "coffee",
                "Prefers pour-over Ethiopian light roast", CoreMemoryAuthor.MEMORY_CURATOR, null, 2);
        assertThat(e2.id()).isEqualTo(e1.id());
        assertThat(e2.rev()).isGreaterThan(e1.rev());

        CoreMemoryTree tree1 = coreRepo.loadTree(user.id(), a1.id());
        assertThat(tree1.latestRev()).isEqualTo(e2.rev());
        assertThat(tree1.sections()).hasSize(1);
        assertThat(tree1.sections().get(0).entries()).hasSize(1);
        assertThat(coreRepo.loadTree(user.id(), a2.id()).sections()).isEmpty();

        List<CoreMemoryRevision> revs = coreRepo.listRevisionsAfter(user.id(), a1.id(), e1.rev());
        assertThat(revs).hasSize(1);
        assertThat(revs.get(0).valueAfter()).contains("Ethiopian");

        CoreMemoryRevision delRev = coreRepo.deleteEntryById(user.id(), a1.id(), e2.id(), CoreMemoryAuthor.USER)
                .orElseThrow();
        assertThat(delRev.op()).isEqualTo("delete");
        assertThat(coreRepo.loadTree(user.id(), a1.id()).sections().get(0).entries()).isEmpty();

        // 2. L2 Episodic Memory: advisory lock, tags, supersedes_id invalidation, text search
        AtomicBoolean lockedRan = new AtomicBoolean(false);
        episodicRepo.withAssistantAdvisoryLock(a1.id(), () -> {
            lockedRan.set(true);
            EpisodicMemory m1 = episodicRepo.create(new NewEpisodicMemory(
                    user.id(), a1.id(), null, "User works in Shanghai",
                    List.of("location", "work"), 4, null));
            EpisodicMemory m2 = episodicRepo.create(new NewEpisodicMemory(
                    user.id(), a1.id(), null, "User relocated to Tokyo",
                    List.of("location", "relocation"), 5, m1.id()));
            assertThat(episodicRepo.findById(user.id(), m1.id()).orElseThrow().isActive()).isFalse();
            assertThat(episodicRepo.findById(user.id(), m2.id()).orElseThrow().isActive()).isTrue();
        });
        assertThat(lockedRan).isTrue();
        assertThat(episodicRepo.listTopTags(user.id(), a1.id(), 30)).contains("location", "relocation");
        assertThat(episodicRepo.searchActiveByText(user.id(), a1.id(), "Tokyo", 10)).hasSize(1);
        assertThat(episodicRepo.searchActiveByText(user.id(), a2.id(), "Tokyo", 10)).isEmpty();

        // 3. L3 Epoch Summary & Chunks
        EpochSummary pending = summaryRepo.upsertPending(
                user.id(), a1.id(), 1, 50_000, Instant.now().minusSeconds(3600), Instant.now());
        EpochSummary ready = summaryRepo.saveReadyWithChunks(
                pending.id(), "# Architecture\nUses Temporal", "Architecture Uses Temporal", "en", 120, "gpt-5.2",
                List.of(new NewEpochSummaryChunk(0, "Architecture", "# Architecture\nUses Temporal",
                        "Architecture Uses Temporal", 120, "en")));
        assertThat(ready.status()).isEqualTo(EpochSummaryStatus.READY);
        List<EpochSummaryChunk> chunks = summaryRepo.searchChunksByText(user.id(), a1.id(), "Temporal", 5);
        assertThat(chunks).hasSize(1);
        summaryRepo.markIndexed(ready.id(), Instant.now());

        // 4. Schedules & Webhooks updates
        AssistantSchedule sched = scheduleRepo.create(new NewAssistantSchedule(
                user.id(), a1.id(), "Morning Brief", ScheduleType.CRON, "0 9 * * *",
                null, null, "Asia/Shanghai", "Summarize inbox", true));
        assertThat(scheduleRepo.updateTemporalScheduleId(user.id(), sched.id(), "sched-" + sched.id())).isTrue();
        AssistantSchedule updatedSched = scheduleRepo.update(
                user.id(), sched.id(),
                new AssistantScheduleUpdate("Daily Brief", "0 8 * * *", null, null, null, null, true)).orElseThrow();
        assertThat(updatedSched.name()).isEqualTo("Daily Brief");
        assertThat(scheduleRepo.markTriggered(user.id(), sched.id(), Instant.now(), false)).isTrue();

        AssistantWebhook hook = webhookRepo.create(new NewAssistantWebhook(
                user.id(), a1.id(), "GitHub Alerts", "CI failures", "hash-1", "ywh_abcd"));
        AssistantWebhook rotated = webhookRepo.rotateToken(user.id(), hook.id(), "hash-2", "ywh_efgh").orElseThrow();
        assertThat(rotated.tokenPrefix()).isEqualTo("ywh_efgh");
        assertThat(webhookRepo.findActiveByTokenHash("hash-1")).isEmpty();
        assertThat(webhookRepo.findActiveByTokenHash("hash-2")).isPresent();
        webhookRepo.recordTrigger(hook.id(), Instant.now(), "ok", "");
        AssistantWebhook updatedHook = webhookRepo.update(
                user.id(), hook.id(), new AssistantWebhookUpdate("GH CI", "Updated", false)).orElseThrow();
        assertThat(updatedHook.enabled()).isFalse();
        assertThat(updatedHook.triggerCount()).isEqualTo(1L);
    }
}
