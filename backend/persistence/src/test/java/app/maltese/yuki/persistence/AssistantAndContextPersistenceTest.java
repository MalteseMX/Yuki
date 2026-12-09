package app.maltese.yuki.persistence;

import app.maltese.yuki.domain.account.NewUserAccount;
import app.maltese.yuki.domain.account.UserAccount;
import app.maltese.yuki.domain.agent.AgentRun;
import app.maltese.yuki.domain.agent.AgentRunStatus;
import app.maltese.yuki.domain.agent.ContextCheckpoint;
import app.maltese.yuki.domain.agent.ContextItem;
import app.maltese.yuki.domain.agent.ContextItemType;
import app.maltese.yuki.domain.agent.NewAgentRun;
import app.maltese.yuki.domain.agent.NewContextCheckpoint;
import app.maltese.yuki.domain.agent.NewContextItem;
import app.maltese.yuki.domain.agent.TriggerType;
import app.maltese.yuki.domain.assistant.Assistant;
import app.maltese.yuki.domain.assistant.AssistantSchedule;
import app.maltese.yuki.domain.assistant.AssistantUpdate;
import app.maltese.yuki.domain.assistant.AssistantWebhook;
import app.maltese.yuki.domain.assistant.NewAssistant;
import app.maltese.yuki.domain.assistant.NewAssistantSchedule;
import app.maltese.yuki.domain.assistant.NewAssistantWebhook;
import app.maltese.yuki.domain.assistant.ScheduleType;
import app.maltese.yuki.domain.shared.JsonObject;
import app.maltese.yuki.domain.shared.TokenUsage;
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

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
class AssistantAndContextPersistenceTest {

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
    void schedulesWebhooksRunsAndEpochContextWorkPerAssistant() {
        JooqUserAccountRepository users = new JooqUserAccountRepository(dsl);
        JooqAssistantRepository assistants = new JooqAssistantRepository(dsl);
        JooqAssistantScheduleRepository schedules = new JooqAssistantScheduleRepository(dsl);
        JooqAssistantWebhookRepository webhooks = new JooqAssistantWebhookRepository(dsl);
        JooqAgentRunRepository runs = new JooqAgentRunRepository(dsl);
        JooqContextRepository contexts = new JooqContextRepository(dsl);

        UserAccount user = users.create(new NewUserAccount(
                "ctx@yuki.dev", "ctxuser", "hash", "Ctx", "", JsonObject.EMPTY_OBJECT));
        Assistant assistant = assistants.create(new NewAssistant(
                user.id(), "Daily Coach", null, "Helps with habits", "Be concise.",
                "gpt-5.2", JsonObject.EMPTY_OBJECT, JsonObject.EMPTY_OBJECT));

        Assistant patched = assistants.update(user.id(), assistant.id(), new AssistantUpdate(
                "Morning Coach", null, false, null, null, null, null, null, true, false)).orElseThrow();
        assertThat(patched.name()).isEqualTo("Morning Coach");
        assertThat(patched.pinned()).isTrue();
        assertThat(assistants.incrementCoreMemoryRev(user.id(), assistant.id())).isEqualTo(1L);
        assertThat(assistants.advanceEpoch(user.id(), assistant.id(), 1, 2)).isTrue();
        assertThat(assistants.advanceEpoch(user.id(), assistant.id(), 1, 2)).isFalse();

        AssistantSchedule schedule = schedules.create(new NewAssistantSchedule(
                user.id(), assistant.id(), "Morning briefing", ScheduleType.CRON,
                "0 9 * * *", null, null, "Asia/Shanghai", "Summarize today's tasks", true));
        assertThat(schedules.listByUser(user.id())).hasSize(1);
        assertThat(schedules.listByAssistant(user.id(), assistant.id())).extracting(AssistantSchedule::id)
                .containsExactly(schedule.id());

        AssistantWebhook webhook = webhooks.create(new NewAssistantWebhook(
                user.id(), assistant.id(), "GitHub Alerts", "Repo notifications",
                "sha256-token-hash-1", "yk_wh_ab12"));
        assertThat(webhooks.findActiveByTokenHash("sha256-token-hash-1")).isPresent();
        assertThat(webhooks.listByAssistant(user.id(), assistant.id())).extracting(AssistantWebhook::id)
                .containsExactly(webhook.id());

        UUID rootRunId = UUID.randomUUID();
        AgentRun rootRun = runs.create(new NewAgentRun(
                rootRunId, user.id(), assistant.id(), rootRunId, null, 0, "main",
                "assistant-loop:" + user.id() + ":" + assistant.id(), TriggerType.USER_MESSAGE));
        UUID subRunId = UUID.randomUUID();
        runs.create(new NewAgentRun(
                subRunId, user.id(), assistant.id(), rootRunId, rootRunId, 1, "researcher",
                "subagent-run:" + user.id() + ":" + subRunId, TriggerType.SUBAGENT));

        assertThat(runs.findActiveRootRun(user.id(), assistant.id())).map(AgentRun::id).contains(rootRunId);
        assertThat(runs.listByRootRunId(user.id(), rootRunId)).hasSize(2);
        runs.recordStepProgress(rootRun.id(), 2, new TokenUsage(1000, 200, 300, 50));
        AgentRun finished = runs.finish(rootRun.id(), AgentRunStatus.COMPLETED, null).orElseThrow();
        assertThat(finished.status()).isEqualTo(AgentRunStatus.COMPLETED);
        assertThat(finished.usage().inputTokens()).isEqualTo(1000L);

        ContextCheckpoint cp = contexts.saveCheckpoint(new NewContextCheckpoint(
                user.id(), assistant.id(), 2, "Compacted summary", "Core baseline", 1L, 0L, 0L, 42));
        assertThat(contexts.findCheckpoint(assistant.id(), 2)).isPresent();
        assertThat(cp.tokenCount()).isEqualTo(42);

        List<ContextItem> appended = contexts.appendItems(List.of(
                new NewContextItem(user.id(), assistant.id(), rootRunId, 2, 1,
                        ContextItemType.USER_MESSAGE, null, 1L, "{\"text\":\"hi\"}", "hi", 15),
                new NewContextItem(user.id(), assistant.id(), rootRunId, 2, 1,
                        ContextItemType.ASSISTANT_MESSAGE, null, null, "{\"text\":\"hello\"}", "hello", 25)));
        assertThat(appended).hasSize(2);
        assertThat(contexts.listEpochItems(assistant.id(), 2)).hasSize(2);
        assertThat(contexts.sumEpochTokens(assistant.id(), 2)).isEqualTo(40);
    }
}
