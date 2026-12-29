package app.maltese.yuki.persistence;

import app.maltese.yuki.domain.account.NewUserAccount;
import app.maltese.yuki.domain.account.UserAccount;
import app.maltese.yuki.domain.agent.NewAgentRun;
import app.maltese.yuki.domain.agent.TriggerType;
import app.maltese.yuki.domain.assistant.Assistant;
import app.maltese.yuki.domain.assistant.NewAssistant;
import app.maltese.yuki.domain.shared.JsonObject;
import app.maltese.yuki.domain.tool.NewToolApproval;
import app.maltese.yuki.domain.tool.NewToolCall;
import app.maltese.yuki.domain.tool.ReviewDecisionType;
import app.maltese.yuki.domain.tool.RiskLevel;
import app.maltese.yuki.domain.tool.ToolApproval;
import app.maltese.yuki.domain.tool.ToolApprovalStatus;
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

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
class ToolCallAndWorkspacePersistenceTest {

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
                "workspace@yuki.dev", "workspace_user", "hash", "Workspace User", "", JsonObject.EMPTY_OBJECT));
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

        // User-in-the-loop tool approvals lifecycle (approve + expire)
        JooqToolApprovalRepository approvals = new JooqToolApprovalRepository(dsl);
        Instant now = Instant.now();
        ToolApproval pending = approvals.create(new NewToolApproval(
                null, user.id(), assistant.id(), runId, callId,
                "browser_click", "{\"selector\":\"#delete-account\"}", "sha256-frozen-1",
                RiskLevel.CRITICAL, "Click 'Delete Account' on example.com",
                "Irreversible account deletion requires explicit user confirmation",
                now.plusSeconds(600)));
        assertThat(approvals.listByAssistant(user.id(), assistant.id(), ToolApprovalStatus.PENDING, 10))
                .extracting(ToolApproval::id)
                .containsExactly(pending.id());

        ToolApproval approved = approvals.decide(
                user.id(), pending.id(), ToolApprovalStatus.APPROVED, "Confirmed by user", now.plusSeconds(5))
                .orElseThrow();
        assertThat(approved.status()).isEqualTo(ToolApprovalStatus.APPROVED);
        assertThat(approvals.decide(
                user.id(), pending.id(), ToolApprovalStatus.REJECTED, "Too late", now.plusSeconds(6)))
                .isEmpty();

        ToolApproval expiring = approvals.create(new NewToolApproval(
                null, user.id(), assistant.id(), runId, callId,
                "mcp_delete_repo", "{\"repo\":\"demo\"}", "sha256-frozen-2",
                RiskLevel.HIGH, "Delete GitHub repository demo",
                "Destructive remote mutation",
                now.plusSeconds(60)));
        assertThat(approvals.expirePending(now.plusSeconds(120), 10)).isEqualTo(1);
        assertThat(approvals.findById(user.id(), expiring.id()).orElseThrow().status())
                .isEqualTo(ToolApprovalStatus.EXPIRED);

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
