package app.maltese.yuki.persistence;

import app.maltese.yuki.domain.account.AdminAccount;
import app.maltese.yuki.domain.account.AdminRole;
import app.maltese.yuki.domain.account.NewAdminAccount;
import app.maltese.yuki.domain.account.NewUserAccount;
import app.maltese.yuki.domain.account.UserAccount;
import app.maltese.yuki.domain.account.UserSession;
import app.maltese.yuki.domain.catalog.ModelPrice;
import app.maltese.yuki.domain.catalog.ModelProvider;
import app.maltese.yuki.domain.catalog.NewModelPrice;
import app.maltese.yuki.domain.catalog.NewModelProvider;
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

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
class CatalogAndAuthPersistenceTest {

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
    void catalogProvidersAndEffectivePricesWork() {
        JooqModelCatalogRepository catalog = new JooqModelCatalogRepository(dsl);

        ModelProvider primary = catalog.createProvider(new NewModelProvider(
                "openai-primary", "openai_responses", "https://api.openai.com/v1",
                "enc-1", "v1", 100, 10, true, 60, 100_000));
        ModelProvider backup = catalog.createProvider(new NewModelProvider(
                "openai-backup", "openai_responses", "https://backup.example.com/v1",
                "enc-2", "v1", 50, 20, true, 30, 50_000));

        List<ModelProvider> enabled = catalog.listEnabledProviders();
        assertThat(enabled).extracting(ModelProvider::name)
                .containsExactly("openai-primary", "openai-backup");

        catalog.updateProviderEnabled(backup.id(), false);
        assertThat(catalog.listEnabledProviders()).extracting(ModelProvider::id)
                .containsExactly(primary.id());

        Instant t0 = Instant.parse("2026-01-01T00:00:00Z");
        Instant t1 = Instant.parse("2026-06-01T00:00:00Z");
        catalog.createPrice(new NewModelPrice("gpt-5.2", 3_000_000L, 750_000L, 12_000_000L, t0));
        catalog.createPrice(new NewModelPrice("gpt-5.2", 2_000_000L, 500_000L, 8_000_000L, t1));

        ModelPrice oldActive = catalog.findActivePrice("gpt-5.2", Instant.parse("2026-03-01T00:00:00Z")).orElseThrow();
        assertThat(oldActive.inputMicrosPer1M()).isEqualTo(3_000_000L);

        ModelPrice newActive = catalog.findActivePrice("gpt-5.2", Instant.parse("2026-12-01T00:00:00Z")).orElseThrow();
        assertThat(newActive.inputMicrosPer1M()).isEqualTo(2_000_000L);
    }

    @Test
    void sessionsAndAdminAccountsWork() {
        JooqUserAccountRepository users = new JooqUserAccountRepository(dsl);
        JooqUserSessionRepository sessions = new JooqUserSessionRepository(dsl);
        JooqAdminAccountRepository admins = new JooqAdminAccountRepository(dsl);

        UserAccount u = users.create(new NewUserAccount("sess@example.com", "hash", "Sess", "UTC"));
        Instant exp = Instant.now().plusSeconds(3600);
        UserSession s = sessions.create(u.id(), "sha256-refresh-1", "Chrome", exp);
        assertThat(s.isActive(Instant.now())).isTrue();
        assertThat(sessions.findByRefreshTokenHash("sha256-refresh-1")).isPresent();

        assertThat(sessions.revoke(s.id(), Instant.now())).isTrue();
        assertThat(sessions.findById(s.id()).orElseThrow().isActive(Instant.now())).isFalse();

        AdminAccount admin = admins.create(new NewAdminAccount(
                "Root@Example.com", "admin-hash", "Root", AdminRole.SUPER_ADMIN));
        assertThat(admins.findByEmail("root@example.com")).isPresent();
        assertThat(admins.countAll()).isEqualTo(1L);
        assertThat(admin.role()).isEqualTo(AdminRole.SUPER_ADMIN);
    }
}
