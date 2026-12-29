package app.maltese.yuki.persistence;

import app.maltese.yuki.domain.account.NewUserAccount;
import app.maltese.yuki.domain.account.UserAccount;
import app.maltese.yuki.domain.agent.AgentRun;
import app.maltese.yuki.domain.agent.NewAgentRun;
import app.maltese.yuki.domain.agent.TriggerType;
import app.maltese.yuki.domain.assistant.Assistant;
import app.maltese.yuki.domain.assistant.NewAssistant;
import app.maltese.yuki.domain.shared.JsonObject;
import app.maltese.yuki.domain.tool.NewToolCall;
import app.maltese.yuki.domain.tool.ProgramStep;
import app.maltese.yuki.domain.tool.ToolCallRecord;
import app.maltese.yuki.domain.tool.ToolCallStatus;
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

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
class PtcJournalPersistenceTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = PostgresTestContainerSupport.newContainer()
            .withDatabaseName("yuki_test")
            .withUsername("yuki")
            .withPassword("yuki");

    private static HikariDataSource dataSource;
    private static DSLContext dsl;

    @BeforeAll
    static void setUp() {
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(POSTGRES.getJdbcUrl());
        config.setUsername(POSTGRES.getUsername());
        config.setPassword(POSTGRES.getPassword());
        dataSource = new HikariDataSource(config);
        Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate();
        dsl = DSL.using(dataSource, SQLDialect.POSTGRES);
    }

    @AfterAll
    static void tearDown() {
        if (dataSource != null) {
            dataSource.close();
        }
    }

    @Test
    void transitionsProgramStepsFromPlanToResultAndReservesChildToolCallsIdempotently() {
        JooqUserAccountRepository users = new JooqUserAccountRepository(dsl);
        JooqAssistantRepository assistants = new JooqAssistantRepository(dsl);
        JooqAgentRunRepository runs = new JooqAgentRunRepository(dsl);
        JooqProgramStepRepository programSteps = new JooqProgramStepRepository(dsl);
        JooqToolCallRepository toolCalls = new JooqToolCallRepository(dsl);

        UserAccount user = users.create(new NewUserAccount(
                "ptc@example.com", "ptc_user", "PTC User", "hash", "b".repeat(64), new JsonObject("{}")));
        Assistant assistant = assistants.create(new NewAssistant(
                user.id(), "PTC Assistant", null, "", "You execute programs safely.", "gpt-4.1",
                new JsonObject("{}"), new JsonObject("{}")));
        UUID runId = UUID.randomUUID();
        AgentRun run = runs.create(new NewAgentRun(
                runId, user.id(), assistant.id(), runId, null, 0, "main", "gpt-4.1", TriggerType.USER_MESSAGE));

        programSteps.savePlan(run.id(), 1, "{\"code\":\"return 42;\"}");
        ProgramStep planned = programSteps.find(run.id(), 1).orElseThrow();
        assertThat(planned.planJson()).contains("return 42;");
        assertThat(planned.resultJson()).isNull();

        programSteps.saveResult(run.id(), 1, "{\"output\":\"42\"}");
        ProgramStep completed = programSteps.find(run.id(), 1).orElseThrow();
        assertThat(completed.planJson()).isNull();
        assertThat(completed.resultJson()).contains("42");

        UUID parentCallId = UUID.randomUUID();
        toolCalls.create(new NewToolCall(
                parentCallId, user.id(), assistant.id(), run.id(), 1, 1, null, null, "call_parent", "run_code", "{}"));
        UUID childId = UUID.randomUUID();
        NewToolCall childCall = new NewToolCall(
                childId, user.id(), assistant.id(), run.id(), 1, 1, parentCallId, 1, "",
                "workspace_read", "{\"path\":\"a.txt\"}");

        assertThat(toolCalls.insertIfAbsent(childCall)).isTrue();
        assertThat(toolCalls.insertIfAbsent(childCall)).isFalse();
        assertThat(toolCalls.findByParentAndIndex(parentCallId, 1)).isPresent();

        toolCalls.markOutcomeUnknown(childId, "worker crashed mid-execution");
        ToolCallRecord unknown = toolCalls.findById(childId).orElseThrow();
        assertThat(unknown.status()).isEqualTo(ToolCallStatus.OUTCOME_UNKNOWN);
    }
}
