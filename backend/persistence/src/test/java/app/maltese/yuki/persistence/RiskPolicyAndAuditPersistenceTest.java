package app.maltese.yuki.persistence;

import app.maltese.yuki.domain.account.NewUserAccount;
import app.maltese.yuki.domain.account.UserAccount;
import app.maltese.yuki.domain.audit.AuditEvent;
import app.maltese.yuki.domain.audit.NewAuditEvent;
import app.maltese.yuki.domain.audit.RiskPolicy;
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

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
class RiskPolicyAndAuditPersistenceTest {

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
    void publishesVersionedSingleActiveRiskPoliciesAndRecordsAuditEvents() {
        JooqUserAccountRepository users = new JooqUserAccountRepository(dsl);
        JooqRiskPolicyRepository policies = new JooqRiskPolicyRepository(dsl);
        JooqAuditEventRepository audits = new JooqAuditEventRepository(dsl);

        UserAccount user = users.create(new NewUserAccount(
                "governance@example.com", "governance_user", "Governance User",
                "hash", "a".repeat(64), new JsonObject("{}")));

        RiskPolicy first = policies.publish("{\"rules\":[{\"id\":\"r1\",\"action\":\"DENY\"}]}", "initial", null);
        RiskPolicy second = policies.publish(
                "{\"rules\":[{\"id\":\"r2\",\"action\":\"REQUIRE_USER_APPROVAL\"}]}", "require-approval", null);

        assertThat(second.version()).isGreaterThan(first.version());
        assertThat(policies.findActive())
                .isPresent()
                .get()
                .extracting(RiskPolicy::version)
                .isEqualTo(second.version());
        assertThat(policies.listRecent(10)).hasSize(2);

        AuditEvent recorded = audits.record(new NewAuditEvent(
                null, user.id(), "system", "policy-cache", "risk_policy", "publish",
                "high", "success", "risk_policy", String.valueOf(second.version()), "{\"note\":\"published\"}"));
        assertThat(audits.listRecent(user.id(), "risk_policy", 10))
                .extracting(AuditEvent::id)
                .contains(recorded.id());
    }
}
