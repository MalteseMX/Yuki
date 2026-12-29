package app.maltese.yuki.persistence;

import app.maltese.yuki.domain.account.AccountStatus;
import app.maltese.yuki.domain.account.AdminAccount;
import app.maltese.yuki.domain.account.AdminRole;
import app.maltese.yuki.domain.account.AdminSession;
import app.maltese.yuki.domain.account.NewAdminAccount;
import app.maltese.yuki.domain.catalog.ModelProvider;
import app.maltese.yuki.domain.catalog.NewModelProvider;
import app.maltese.yuki.domain.catalog.NewProviderModel;
import app.maltese.yuki.domain.catalog.ProviderModel;
import app.maltese.yuki.domain.catalog.ProviderModelUpdate;
import app.maltese.yuki.domain.catalog.ProviderUpdate;
import app.maltese.yuki.domain.settings.SystemSettings;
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
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
class ProviderCatalogAndAdminSecurityPersistenceTest {

    @Container
    static final PostgreSQLContainer<?> PG = PostgresTestContainerSupport.newContainer()
            .withDatabaseName("yuki_catalog_security_test")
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
    void supportsSearchProvidersProviderModelsSystemSettingsAndAdminSecurity() {
        JooqModelCatalogRepository catalog = new JooqModelCatalogRepository(dsl);
        JooqSystemSettingsRepository settingsRepo = new JooqSystemSettingsRepository(dsl);
        JooqAdminAccountRepository adminRepo = new JooqAdminAccountRepository(dsl);
        JooqAdminSessionRepository sessionRepo = new JooqAdminSessionRepository(dsl);

        // Initial migration seeds OpenAI (llm, unconfigured) + Tavily (search, unconfigured) + 2 models
        assertThat(catalog.listAllProvidersByCategory("llm")).hasSize(1);
        assertThat(catalog.listAllProvidersByCategory("search")).hasSize(1);
        // Unconfigured seeded providers must NOT be returned as enabled for live routing
        assertThat(catalog.listEnabledProviders()).isEmpty();
        assertThat(catalog.listEnabledProvidersByCategory("search")).isEmpty();

        // Configure Tavily search provider API key & cache TTL
        ModelProvider tavilySeed = catalog.listAllProvidersByCategory("search").getFirst();
        ModelProvider tavilyUpdated = catalog.updateProvider(
                tavilySeed.id(),
                new ProviderUpdate(
                        null, "https://api.tavily.com",
                        "enc-tvly", "tvly…9999", "v1", false,
                        null, null, true, null, null,
                        new JsonObject("{\"timeoutSeconds\":25,\"cacheTtlSeconds\":900}"), true)).orElseThrow();
        assertThat(tavilyUpdated.hasApiKey()).isTrue();
        assertThat(tavilyUpdated.apiKeyHint()).isEqualTo("tvly…9999");
        assertThat(catalog.findDefaultEnabledProvider("search")).isPresent();
        // Search provider must NEVER appear in LLM enabled providers!
        assertThat(catalog.listEnabledProviders()).isEmpty();

        // Add an LLM provider and attach a custom chat model marked as default
        ModelProvider customGateway = catalog.createProvider(new NewModelProvider(
                "Custom Gateway", "llm", "openai_responses", "https://gateway.example.com/v1",
                "enc-sk", "sk-g…1234", "v1", 100, 1, true, 120, 500_000,
                new JsonObject("{\"timeoutSeconds\":300}"), true));
        assertThat(catalog.listEnabledProviders()).extracting(ModelProvider::id).containsExactly(customGateway.id());

        ProviderModel customModel = catalog.createModel(new NewProviderModel(
                customGateway.id(), "gpt-5.4-pro", "GPT-5.4 Pro", "chat",
                500_000, 128_000, 0, true, true, "high", true, true, 5));
        assertThat(customModel.providerName()).isEqualTo("Custom Gateway");
        assertThat(customModel.isDefault()).isTrue();
        assertThat(catalog.listModels(null, "chat", true)).hasSize(2);
        // Previous seeded chat default must have been cleared
        long defaultChatCount = catalog.listModels(null, "chat", false).stream()
                .filter(ProviderModel::isDefault).count();
        assertThat(defaultChatCount).isEqualTo(1);

        ProviderModel edited = catalog.updateModel(
                customModel.id(),
                new ProviderModelUpdate(
                        null, null, "GPT-5.4 Pro Max", null,
                        null, null, null, null, null, "xhigh", null, false, 1)).orElseThrow();
        assertThat(edited.displayName()).isEqualTo("GPT-5.4 Pro Max");
        assertThat(edited.enabled()).isFalse();
        assertThat(catalog.deleteModel(customModel.id())).isTrue();

        // System settings upsert + reload
        SystemSettings baseline = settingsRepo.load();
        assertThat(baseline.defaultModel()).isEqualTo("gpt-5.4");
        SystemSettings updatedSettings = settingsRepo.upsert(Map.of(
                "defaultModel", "\"gpt-5.4-pro\"",
                "reviewerModel", "\"gpt-5.4-mini\"",
                "compactRatio", "0.75",
                "softStepWarn", "300"
        ), null);
        assertThat(updatedSettings.defaultModel()).isEqualTo("gpt-5.4-pro");
        assertThat(updatedSettings.reviewerModel()).isEqualTo("gpt-5.4-mini");
        assertThat(updatedSettings.compactRatio()).isEqualTo(0.75);
        assertThat(updatedSettings.softStepWarn()).isEqualTo(300);

        // Admin RBAC + TOTP + Recovery Codes + Sessions
        AdminAccount superAdmin = adminRepo.create(new NewAdminAccount(
                "root@example.com", "hash-1", "Root Admin", AdminRole.SUPER_ADMIN));
        AdminAccount auditor = adminRepo.create(new NewAdminAccount(
                "audit@example.com", "hash-2", "Auditor", AdminRole.AUDITOR));
        assertThat(adminRepo.listAll("audit", 10, 0)).hasSize(1);
        AdminAccount promoted = adminRepo.updateAdmin(auditor.id(), "Lead Admin", AdminRole.ADMIN, AccountStatus.ACTIVE)
                .orElseThrow();
        assertThat(promoted.role()).isEqualTo(AdminRole.ADMIN);

        adminRepo.savePendingTotpSecret(superAdmin.id(), "enc-pending");
        assertThat(adminRepo.findById(superAdmin.id()).orElseThrow().totpPendingSecretEnc()).isEqualTo("enc-pending");
        adminRepo.enableTotp(superAdmin.id(), "enc-secret", List.of("hash-code-1", "hash-code-2"));
        AdminAccount withTotp = adminRepo.findById(superAdmin.id()).orElseThrow();
        assertThat(withTotp.totpEnabled()).isTrue();
        assertThat(withTotp.totpPendingSecretEnc()).isNull();
        assertThat(adminRepo.consumeRecoveryCode(superAdmin.id(), "hash-code-1")).isTrue();
        assertThat(adminRepo.consumeRecoveryCode(superAdmin.id(), "hash-code-1")).isFalse();
        adminRepo.disableTotp(superAdmin.id());
        assertThat(adminRepo.findById(superAdmin.id()).orElseThrow().totpEnabled()).isFalse();

        Instant now = Instant.now();
        AdminSession s1 = sessionRepo.create(superAdmin.id(), "Chrome", "127.0.0.1", "Mozilla/5.0", now.plusSeconds(3600));
        AdminSession s2 = sessionRepo.create(superAdmin.id(), "Firefox", "127.0.0.2", "Mozilla/5.0", now.plusSeconds(3600));
        assertThat(sessionRepo.listActiveByAdmin(superAdmin.id(), now)).hasSize(2);
        sessionRepo.revokeOthers(superAdmin.id(), s1.id(), now);
        assertThat(sessionRepo.listActiveByAdmin(superAdmin.id(), now)).extracting(AdminSession::id).containsExactly(s1.id());
        sessionRepo.revoke(s1.id(), now);
        assertThat(sessionRepo.listActiveByAdmin(superAdmin.id(), now)).isEmpty();
        assertThat(sessionRepo.findById(s2.id()).orElseThrow().isActive(now)).isFalse();
    }
}
