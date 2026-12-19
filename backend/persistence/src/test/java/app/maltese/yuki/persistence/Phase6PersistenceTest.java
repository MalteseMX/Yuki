package app.maltese.yuki.persistence;

import app.maltese.yuki.domain.account.NewUserAccount;
import app.maltese.yuki.domain.account.UserAccount;
import app.maltese.yuki.domain.agent.AgentRun;
import app.maltese.yuki.domain.agent.NewAgentRun;
import app.maltese.yuki.domain.agent.TriggerType;
import app.maltese.yuki.domain.assistant.Assistant;
import app.maltese.yuki.domain.assistant.NewAssistant;
import app.maltese.yuki.domain.audit.AuditEvent;
import app.maltese.yuki.domain.audit.NewAuditEvent;
import app.maltese.yuki.domain.audit.RiskPolicy;
import app.maltese.yuki.domain.mcp.McpServer;
import app.maltese.yuki.domain.mcp.McpServerUpdate;
import app.maltese.yuki.domain.mcp.NewMcpServer;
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
class Phase6PersistenceTest {

    @Container
    static final PostgreSQLContainer<?> PG = PostgresTestContainerSupport.newContainer()
            .withDatabaseName("yuki_test")
            .withUsername("yuki")
            .withPassword("yuki");

    private static HikariDataSource dataSource;
    private static DSLContext dsl;

    @BeforeAll
    static void setUp() {
        HikariConfig cfg = new HikariConfig();
        cfg.setJdbcUrl(PG.getJdbcUrl());
        cfg.setUsername(PG.getUsername());
        cfg.setPassword(PG.getPassword());
        dataSource = new HikariDataSource(cfg);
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
    void riskPolicyAuditProgramStepsToolCallReservationAndMcpServerWorkEndToEnd() {
        JooqUserAccountRepository users = new JooqUserAccountRepository(dsl);
        JooqAssistantRepository assistants = new JooqAssistantRepository(dsl);
        JooqAgentRunRepository runs = new JooqAgentRunRepository(dsl);
        JooqRiskPolicyRepository policies = new JooqRiskPolicyRepository(dsl);
        JooqAuditEventRepository audits = new JooqAuditEventRepository(dsl);
        JooqProgramStepRepository programSteps = new JooqProgramStepRepository(dsl);
        JooqToolCallRepository toolCalls = new JooqToolCallRepository(dsl);
        JooqMcpServerRepository mcpServers = new JooqMcpServerRepository(dsl);

        UserAccount user = users.create(new NewUserAccount(
                "phase6@example.com", "phase6_user", "Phase 6", "hash", "a".repeat(64), new JsonObject("{}")));
        Assistant assistant = assistants.create(new NewAssistant(
                user.id(), "Security Assistant", null, "", "You help safely.", "gpt-4.1",
                new JsonObject("{}"), new JsonObject("{}")));
        UUID runId = UUID.randomUUID();
        AgentRun run = runs.create(new NewAgentRun(
                runId, user.id(), assistant.id(), runId, null, 0, "main", "gpt-4.1", TriggerType.USER_MESSAGE));

        // 1. Risk policies versioned single-active publishing
        RiskPolicy v1 = policies.publish("{\"rules\":[{\"id\":\"r1\",\"action\":\"DENY\"}]}", "v1", null);
        RiskPolicy v2 = policies.publish("{\"rules\":[{\"id\":\"r2\",\"action\":\"REQUIRE_USER_APPROVAL\"}]}", "v2", null);
        assertThat(v2.version()).isGreaterThan(v1.version());
        assertThat(policies.findActive()).isPresent().get().extracting(RiskPolicy::version).isEqualTo(v2.version());
        assertThat(policies.listRecent(10)).hasSize(2);

        // 2. Audit events
        AuditEvent ev = audits.record(new NewAuditEvent(
                null, user.id(), "system", "policy-cache", "risk_policy", "publish",
                "high", "success", "risk_policy", String.valueOf(v2.version()), "{\"note\":\"v2\"}"));
        assertThat(audits.listRecent(user.id(), "risk_policy", 10)).extracting(AuditEvent::id).contains(ev.id());

        // 3. Program steps plan -> result transition
        programSteps.savePlan(run.id(), 1, "{\"code\":\"return 42;\"}");
        ProgramStep planStep = programSteps.find(run.id(), 1).orElseThrow();
        assertThat(planStep.planJson()).contains("return 42;");
        assertThat(planStep.resultJson()).isNull();

        programSteps.saveResult(run.id(), 1, "{\"output\":\"42\"}");
        ProgramStep resultStep = programSteps.find(run.id(), 1).orElseThrow();
        assertThat(resultStep.planJson()).isNull();
        assertThat(resultStep.resultJson()).contains("42");

        // 4. Deterministic PTC child tool call reservation & outcome_unknown
        UUID parentCallId = UUID.randomUUID();
        toolCalls.create(new NewToolCall(
                parentCallId, user.id(), assistant.id(), run.id(), 1, 1, null, null, "call_p", "run_code", "{}"));
        UUID childId = UUID.randomUUID();
        NewToolCall childCall = new NewToolCall(
                childId, user.id(), assistant.id(), run.id(), 1, 1, parentCallId, 1, "", "workspace_read", "{\"path\":\"a.txt\"}");
        assertThat(toolCalls.insertIfAbsent(childCall)).isTrue();
        assertThat(toolCalls.insertIfAbsent(childCall)).isFalse();
        assertThat(toolCalls.findByParentAndIndex(parentCallId, 1)).isPresent();
        toolCalls.markOutcomeUnknown(childId, "worker crashed mid-execution");
        ToolCallRecord unknown = toolCalls.findById(childId).orElseThrow();
        assertThat(unknown.status()).isEqualTo(ToolCallStatus.OUTCOME_UNKNOWN);

        // 5. MCP Server CRUD
        McpServer created = mcpServers.create(new NewMcpServer(
                null, user.id(), "GitHub MCP", "https://mcp.example.com/rpc", "enc-headers", "v1", true, true));
        assertThat(mcpServers.listByUser(user.id(), true)).hasSize(1);
        McpServer updated = mcpServers.update(user.id(), created.id(), new McpServerUpdate(
                "GitHub MCP v2", null, null, null, null, true, "[{\"name\":\"list_issues\"}]")).orElseThrow();
        assertThat(updated.name()).isEqualTo("GitHub MCP v2");
        assertThat(updated.cachedToolsJson()).contains("list_issues");
        assertThat(mcpServers.delete(user.id(), created.id())).isTrue();
        assertThat(mcpServers.listByUser(user.id(), false)).isEmpty();
    }
}
