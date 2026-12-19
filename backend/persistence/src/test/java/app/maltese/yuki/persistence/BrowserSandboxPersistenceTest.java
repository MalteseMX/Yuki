package app.maltese.yuki.persistence;

import app.maltese.yuki.domain.account.NewUserAccount;
import app.maltese.yuki.domain.account.UserAccount;
import app.maltese.yuki.domain.assistant.Assistant;
import app.maltese.yuki.domain.assistant.NewAssistant;
import app.maltese.yuki.domain.browser.BrowserSandbox;
import app.maltese.yuki.domain.browser.BrowserStatus;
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
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
class BrowserSandboxPersistenceTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = PostgresTestContainerSupport.newContainer()
            .withDatabaseName("yuki")
            .withUsername("yuki")
            .withPassword("yukipassword");

    private static HikariDataSource dataSource;
    private static DSLContext dsl;

    @BeforeAll
    static void initDatabase() {
        Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .load()
                .migrate();
        HikariConfig cfg = new HikariConfig();
        cfg.setJdbcUrl(POSTGRES.getJdbcUrl());
        cfg.setUsername(POSTGRES.getUsername());
        cfg.setPassword(POSTGRES.getPassword());
        dataSource = new HikariDataSource(cfg);
        dsl = DSL.using(dataSource, SQLDialect.POSTGRES);
    }

    @AfterAll
    static void closeDatabase() {
        if (dataSource != null) {
            dataSource.close();
        }
    }

    @Test
    void upsertLifecycleTransitionsAndIdleQueryWorkOnPostgres17() {
        JooqUserAccountRepository users = new JooqUserAccountRepository(dsl);
        JooqAssistantRepository assistants = new JooqAssistantRepository(dsl);
        JooqBrowserSandboxRepository browsers = new JooqBrowserSandboxRepository(dsl);

        UserAccount user = users.create(new NewUserAccount(
                "browser-owner@example.com", "browser_owner", "bcrypt-hash", "Browser Owner", "", JsonObject.EMPTY_OBJECT));
        Assistant assistant = assistants.create(new NewAssistant(
                user.id(), "Yuki Browser", null, "", "", "", JsonObject.EMPTY_OBJECT, JsonObject.EMPTY_OBJECT));

        Instant started = Instant.now().minusSeconds(1200);
        BrowserSandbox initial = new BrowserSandbox(
                UUID.randomUUID(),
                user.id(),
                assistant.id(),
                "sbx-e2b-001",
                "yuki-browser-v1",
                BrowserStatus.RUNNING,
                "",
                "wrapped-dek-v1",
                "enc-envd-token",
                "enc-traffic-token",
                started,
                null,
                null,
                started,
                started);

        BrowserSandbox saved = browsers.upsert(initial);
        assertThat(saved.externalId()).isEqualTo("sbx-e2b-001");
        assertThat(saved.status()).isEqualTo(BrowserStatus.RUNNING);
        assertThat(browsers.findByAssistantId(user.id(), assistant.id())).isPresent();

        List<BrowserSandbox> idle = browsers.listRunningStartedBefore(Instant.now().minusSeconds(900), 10);
        assertThat(idle).extracting(BrowserSandbox::assistantId).contains(assistant.id());

        Instant backupAt = Instant.now();
        BrowserSandbox paused = browsers.updateLifecycle(
                assistant.id(), BrowserStatus.PAUSED, "", null, backupAt, backupAt).orElseThrow();
        assertThat(paused.status()).isEqualTo(BrowserStatus.PAUSED);
        assertThat(paused.pausedAt()).isNotNull();
        assertThat(paused.lastBackupAt()).isNotNull();

        assertThat(browsers.listRunningStartedBefore(Instant.now(), 10))
                .extracting(BrowserSandbox::assistantId)
                .doesNotContain(assistant.id());
    }
}
