package app.maltese.yuki.persistence;

import app.maltese.yuki.domain.account.NewUserAccount;
import app.maltese.yuki.domain.account.UserAccount;
import app.maltese.yuki.domain.admin.AdminOperationalStats;
import app.maltese.yuki.domain.admin.AdminRunTrace;
import app.maltese.yuki.domain.admin.AdminUserSummary;
import app.maltese.yuki.domain.agent.AgentRun;
import app.maltese.yuki.domain.agent.NewAgentRun;
import app.maltese.yuki.domain.agent.TriggerType;
import app.maltese.yuki.domain.assistant.Assistant;
import app.maltese.yuki.domain.assistant.AssistantTemplate;
import app.maltese.yuki.domain.assistant.AssistantTemplateUpdate;
import app.maltese.yuki.domain.assistant.NewAssistant;
import app.maltese.yuki.domain.assistant.NewAssistantTemplate;
import app.maltese.yuki.domain.assistant.NewAssistantWebhook;
import app.maltese.yuki.domain.catalog.ModelPrice;
import app.maltese.yuki.domain.catalog.ModelProvider;
import app.maltese.yuki.domain.catalog.NewModelPrice;
import app.maltese.yuki.domain.catalog.NewModelProvider;
import app.maltese.yuki.domain.catalog.ProviderUpdate;
import app.maltese.yuki.domain.shared.JsonObject;
import app.maltese.yuki.domain.tool.NewToolApproval;
import app.maltese.yuki.domain.tool.NewToolCall;
import app.maltese.yuki.domain.tool.RiskLevel;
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
class AdminConsolePersistenceTest {

    @Container
    static final PostgreSQLContainer<?> PG = PostgresTestContainerSupport.newContainer()
            .withDatabaseName("yuki_admin_test")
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
    void exercisesFullAdminConsoleQueriesAndMutations() {
        JooqUserAccountRepository users = new JooqUserAccountRepository(dsl);
        JooqCreditRepository credits = new JooqCreditRepository(dsl);
        JooqAssistantRepository assistants = new JooqAssistantRepository(dsl);
        JooqAgentRunRepository runs = new JooqAgentRunRepository(dsl);
        JooqToolCallRepository toolCalls = new JooqToolCallRepository(dsl);
        JooqToolApprovalRepository approvals = new JooqToolApprovalRepository(dsl);
        JooqAssistantWebhookRepository webhooks = new JooqAssistantWebhookRepository(dsl);
        JooqModelCatalogRepository catalog = new JooqModelCatalogRepository(dsl);
        JooqRiskPolicyRepository policies = new JooqRiskPolicyRepository(dsl);
        JooqAdminConsoleRepository admin = new JooqAdminConsoleRepository(dsl);

        UserAccount u = users.create(new NewUserAccount(
                "alice@example.com", "alice", "hash", "Alice", "localKeyEnc", JsonObject.EMPTY_OBJECT));
        credits.ensureAccount(u.id());

        Assistant a = assistants.create(new NewAssistant(
                u.id(), "Researcher", null, "Bio", "Prompt", "gpt-5",
                JsonObject.EMPTY_OBJECT, JsonObject.EMPTY_OBJECT));

        UUID rootRunId = UUID.randomUUID();
        AgentRun run = runs.create(new NewAgentRun(
                rootRunId, u.id(), a.id(), rootRunId, null, 0, "main", "wf-1", TriggerType.USER_MESSAGE));
        UUID tcId = UUID.randomUUID();
        toolCalls.insertIfAbsent(new NewToolCall(
                tcId, u.id(), a.id(), run.id(), 1, 1, null, null, "", "web_search", "{\"q\":\"yuki\"}"));
        approvals.create(new NewToolApproval(
                UUID.randomUUID(), u.id(), a.id(), run.id(), tcId, "web_search", "{}",
                "deadbeef", RiskLevel.HIGH, "Confirm search", "rule", Instant.now().plusSeconds(300)));

        var wh = webhooks.create(new NewAssistantWebhook(
                u.id(), a.id(), "CI Hook", "desc", "hash-123", "wh_123"));

        // 1. Operational stats
        AdminOperationalStats stats = admin.loadOperationalStats();
        assertThat(stats.totalUsers()).isGreaterThanOrEqualTo(1);
        assertThat(stats.activeUsers()).isGreaterThanOrEqualTo(1);
        assertThat(stats.totalAssistants()).isGreaterThanOrEqualTo(1);
        assertThat(stats.pendingApprovals()).isGreaterThanOrEqualTo(1);

        // 2. Users list + suspend + restore
        List<AdminUserSummary> userList = admin.listUsers("alice", "active", 20, 0);
        assertThat(userList).hasSize(1);
        assertThat(userList.get(0).assistantCount()).isEqualTo(1L);

        AdminUserSummary suspended = admin.updateUser(u.id(), "suspended", "Alice Lin").orElseThrow();
        assertThat(suspended.status()).isEqualTo("suspended");
        assertThat(suspended.displayName()).isEqualTo("Alice Lin");
        admin.updateUser(u.id(), "active", null);

        // 3. Credits accounts + freeze/unfreeze
        assertThat(admin.listCreditAccounts("alice", null, 20, 0)).hasSize(1);
        var frozen = admin.updateCreditAccountStatus(u.id(), "frozen", "manual review").orElseThrow();
        assertThat(frozen.status()).isEqualTo("frozen");
        assertThat(frozen.frozenReason()).isEqualTo("manual review");
        admin.updateCreditAccountStatus(u.id(), "active", "");

        // 4. Templates CRUD (owned by AssistantTemplateRepository)
        JooqAssistantTemplateRepository templates = new JooqAssistantTemplateRepository(dsl);
        AssistantTemplate tpl = templates.create(new NewAssistantTemplate(
                "Coder", "", "Code helper", "Write clean Java", "gpt-5",
                JsonObject.EMPTY_OBJECT, JsonObject.EMPTY_OBJECT, 10, true));
        assertThat(templates.listAll()).extracting(AssistantTemplate::id).contains(tpl.id());
        AssistantTemplate updatedTpl = templates.update(
                tpl.id(), new AssistantTemplateUpdate(
                        "Senior Coder", null, null, null, null, null, null, 5, false)).orElseThrow();
        assertThat(updatedTpl.name()).isEqualTo("Senior Coder");
        assertThat(updatedTpl.enabled()).isFalse();
        assertThat(templates.delete(tpl.id())).isTrue();

        // 5. Runs, Trace, Tool calls, Approvals
        assertThat(admin.listRuns("running", null, 20, 0)).hasSize(1);
        AdminRunTrace trace = admin.getRunTrace(run.id()).orElseThrow();
        assertThat(trace.toolCalls()).hasSize(1);
        assertThat(trace.approvals()).hasSize(1);
        assertThat(admin.listToolCalls(null, null, "web", 20, 0)).hasSize(1);
        assertThat(admin.listApprovals("pending", 20, 0)).hasSize(1);

        // 6. Webhooks admin disable
        assertThat(admin.listWebhooks("CI", 20, 0)).hasSize(1);
        var disabledWh = admin.updateWebhookAdminDisabled(wh.id(), true).orElseThrow();
        assertThat(disabledWh.disabledByAdmin()).isTrue();

        // 7. Model providers update/delete + model prices list + risk policy history (owned by domain repos)
        ModelProvider provider = catalog.createProvider(new NewModelProvider(
                "openai-admin-test", "openai_responses", "https://api.openai.com/v1",
                "enc", "v1", 100, 1, true, 60, 100_000));
        ModelProvider updatedProv = catalog.updateProvider(
                provider.id(), new ProviderUpdate(
                        "openai-renamed", null, null, null, null, false,
                        200, 2, false, 120, 200_000L, null, null)).orElseThrow();
        assertThat(updatedProv.name()).isEqualTo("openai-renamed");
        assertThat(updatedProv.weight()).isEqualTo(200);
        assertThat(catalog.deleteProvider(provider.id())).isTrue();

        catalog.createPrice(new NewModelPrice("gpt-5", 1_250_000L, 125_000L, 10_000_000L, Instant.now()));
        List<ModelPrice> prices = catalog.listPrices("gpt-5", 20);
        assertThat(prices).hasSize(1);

        policies.publish("{\"rules\":[]}", "v1 test", null);
        assertThat(policies.listRecent(10)).isNotEmpty();
    }
}
