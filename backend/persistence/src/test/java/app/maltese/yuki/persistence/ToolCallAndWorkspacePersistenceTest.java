package app.maltese.yuki.persistence;

import app.maltese.yuki.domain.account.NewUserAccount;
import app.maltese.yuki.domain.account.UserAccount;
import app.maltese.yuki.domain.agent.NewAgentRun;
import app.maltese.yuki.domain.agent.TriggerType;
import app.maltese.yuki.domain.assistant.Assistant;
import app.maltese.yuki.domain.assistant.NewAssistant;
import app.maltese.yuki.domain.shared.JsonObject;
import app.maltese.yuki.domain.tool.NewToolCall;
import app.maltese.yuki.domain.tool.ReviewDecisionType;
import app.maltese.yuki.domain.tool.ToolCallRecord;
import app.maltese.yuki.domain.tool.ToolCallStatus;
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

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
class ToolCallAndWorkspacePersistenceTest {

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
    void toolCallsAndPerAssistantWorkspaceSearchMoveWork() {
        JooqUserAccountRepository users = new JooqUserAccountRepository(dsl);
        JooqAssistantRepository assistants = new JooqAssistantRepository(dsl);
        JooqAgentRunRepository runs = new JooqAgentRunRepository(dsl);
        JooqToolCallRepository toolCalls = new JooqToolCallRepository(dsl);
        JooqWorkspaceNodeRepository ws = new JooqWorkspaceNodeRepository(dsl);

        UserAccount user = users.create(new NewUserAccount(
                "phase4@yuki.dev", "phase4user", "hash", "Phase4", "", JsonObject.EMPTY_OBJECT));
        Assistant assistant = assistants.create(new NewAssistant(
                user.id(), "Workspace Demo", null, "", "", "gpt-5.2",
                JsonObject.EMPTY_OBJECT, JsonObject.EMPTY_OBJECT));
        UUID runId = UUID.randomUUID();
        runs.create(new NewAgentRun(runId, user.id(), assistant.id(), runId, null, 0, "main",
                "assistant-loop:" + user.id() + ":" + assistant.id(), TriggerType.USER_MESSAGE));

        UUID callId = UUID.randomUUID();
        ToolCallRecord created = toolCalls.create(new NewToolCall(
                callId, user.id(), assistant.id(), runId, 1, 1, null, null,
                "call_1", "workspace_write", "{\"path\":\"weekly-plan.md\"}"));
        assertThat(created.status()).isEqualTo(ToolCallStatus.RUNNING);

        toolCalls.complete(callId, ToolCallStatus.SUCCEEDED, ReviewDecisionType.SKIPPED, "", "written", 18);
        List<ToolCallRecord> listed = toolCalls.listByRunId(user.id(), runId);
        assertThat(listed).hasSize(1);
        assertThat(listed.get(0).status()).isEqualTo(ToolCallStatus.SUCCEEDED);
        assertThat(listed.get(0).durationMs()).isEqualTo(18);

        // Per-assistant workspace subtree move + search
        ws.upsertDirectory(user.id(), assistant.id(), "notes");
        ws.upsertFile(user.id(), assistant.id(), "notes/plan.md", "text/markdown", 12, "e1", null, "k1", "Deep work mornings");
        ws.upsertFile(user.id(), assistant.id(), "reading-list.csv", "text/csv", 20, "e2", null, "k2", "title,author");

        assertThat(ws.searchByPathOrPreview(user.id(), assistant.id(), "deep work", 10))
                .extracting(WorkspaceNode::path)
                .containsExactly("notes/plan.md");

        WorkspaceNode moved = ws.moveSubtree(user.id(), assistant.id(), "notes", "daily-planner");
        assertThat(moved.path()).isEqualTo("daily-planner");
        assertThat(ws.findActiveByPath(user.id(), assistant.id(), "daily-planner/plan.md")).isPresent();
        assertThat(ws.findActiveByPath(user.id(), assistant.id(), "notes/plan.md")).isEmpty();
        assertThat(ws.listSubtree(user.id(), assistant.id(), "daily-planner")).hasSize(2);
    }
}
