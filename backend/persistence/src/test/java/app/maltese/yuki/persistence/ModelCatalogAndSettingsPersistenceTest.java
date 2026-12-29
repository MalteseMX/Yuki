package app.maltese.yuki.persistence;

import app.maltese.yuki.domain.catalog.ModelPrice;
import app.maltese.yuki.domain.catalog.ModelProvider;
import app.maltese.yuki.domain.catalog.NewModelPrice;
import app.maltese.yuki.domain.catalog.NewModelProvider;
import app.maltese.yuki.domain.catalog.NewProviderModel;
import app.maltese.yuki.domain.catalog.ProviderModel;
import app.maltese.yuki.domain.catalog.ProviderModelUpdate;
import app.maltese.yuki.domain.catalog.ProviderUpdate;
import app.maltese.yuki.domain.settings.SystemSettings;
import app.maltese.yuki.domain.shared.RawJson;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ModelCatalogAndSettingsPersistenceTest {

    private static PostgresTestContainerSupport.IsolatedDatabase db;

    @BeforeAll
    static void setUp() {
        db = PostgresTestContainerSupport.openIsolatedDatabase("catalog_settings");
    }

    @AfterAll
    static void tearDown() {
        if (db != null) {
            db.close();
        }
    }

    @Test
    void managesSeededAndCustomProvidersModelsEffectivePricesAndSystemSettings() {
        JooqModelCatalogRepository catalog = new JooqModelCatalogRepository(db.dsl());
        JooqSystemSettingsRepository settingsRepo = new JooqSystemSettingsRepository(db.dsl());

        // Initial migration seeds OpenAI (llm, unconfigured) + Tavily (search, unconfigured) + 3 models (2 chat, 1 embedding).
        assertThat(catalog.listAllProvidersByCategory("llm")).hasSize(1);
        assertThat(catalog.listAllProvidersByCategory("search")).hasSize(1);
        assertThat(catalog.listEnabledProviders()).isEmpty();
        assertThat(catalog.listEnabledProvidersByCategory("search")).isEmpty();

        // Configure Tavily search provider API key and verify category isolation.
        ModelProvider tavilySeed = catalog.listAllProvidersByCategory("search").getFirst();
        ModelProvider tavilyUpdated = catalog.updateProvider(
                tavilySeed.id(),
                new ProviderUpdate(
                        null, "https://api.tavily.com",
                        "enc-tvly", "tvly…9999", "v1", false,
                        null, null, true, null, null,
                        new RawJson("{\"timeoutSeconds\":25,\"cacheTtlSeconds\":900}"), true)).orElseThrow();
        assertThat(tavilyUpdated.hasApiKey()).isTrue();
        assertThat(tavilyUpdated.apiKeyHint()).isEqualTo("tvly…9999");
        assertThat(catalog.findDefaultEnabledProvider("search")).isPresent();
        assertThat(catalog.listEnabledProviders()).isEmpty();

        // Create LLM providers with priority ordering and toggle enabled state.
        ModelProvider primary = catalog.createProvider(new NewModelProvider(
                "openai-primary", "llm", "openai_responses", "https://api.openai.com/v1",
                "enc-1", "sk-1…0001", "v1", 100, 10, true, 60, 100_000,
                new RawJson("{\"timeoutSeconds\":300}"), true));
        ModelProvider backup = catalog.createProvider(new NewModelProvider(
                "openai-backup", "openai_responses", "https://backup.example.com/v1",
                "enc-2", "v1", 50, 20, true, 30, 50_000));

        List<ModelProvider> enabled = catalog.listEnabledProviders();
        assertThat(enabled).extracting(ModelProvider::name).containsExactly("openai-primary", "openai-backup");

        catalog.updateProviderEnabled(backup.id(), false);
        assertThat(catalog.listEnabledProviders()).extracting(ModelProvider::id).containsExactly(primary.id());

        // Provider models CRUD and single-default enforcement.
        ProviderModel customModel = catalog.createModel(new NewProviderModel(
                primary.id(), "gpt-5.4-pro", "GPT-5.4 Pro", "chat",
                500_000, 128_000, 0, true, true, "high", true, true, 5));
        assertThat(customModel.providerName()).isEqualTo("openai-primary");
        assertThat(customModel.isDefault()).isTrue();
        assertThat(catalog.listModels(null, "chat", true)).hasSize(3);
        assertThat(catalog.listModels(null, "chat", false).stream().filter(ProviderModel::isDefault).count())
                .isEqualTo(1);

        ProviderModel edited = catalog.updateModel(
                customModel.id(),
                new ProviderModelUpdate(
                        null, null, "GPT-5.4 Pro Max", null,
                        null, null, null, null, null, "xhigh", null, false, 1)).orElseThrow();
        assertThat(edited.displayName()).isEqualTo("GPT-5.4 Pro Max");
        assertThat(edited.enabled()).isFalse();
        assertThat(catalog.deleteModel(customModel.id())).isTrue();

        // Effective model prices by timestamp.
        Instant t0 = Instant.parse("2026-01-01T00:00:00Z");
        Instant t1 = Instant.parse("2026-06-01T00:00:00Z");
        catalog.createPrice(new NewModelPrice("gpt-5.2", 3_000_000L, 750_000L, 12_000_000L, t0));
        catalog.createPrice(new NewModelPrice("gpt-5.2", 2_000_000L, 500_000L, 8_000_000L, t1));

        ModelPrice earlierPrice = catalog.findActivePrice("gpt-5.2", Instant.parse("2026-03-01T00:00:00Z")).orElseThrow();
        assertThat(earlierPrice.inputMicrosPer1M()).isEqualTo(3_000_000L);
        ModelPrice laterPrice = catalog.findActivePrice("gpt-5.2", Instant.parse("2026-12-01T00:00:00Z")).orElseThrow();
        assertThat(laterPrice.inputMicrosPer1M()).isEqualTo(2_000_000L);

        // System settings upsert and reload.
        SystemSettings baseline = settingsRepo.load();
        assertThat(baseline.defaultModel()).isEqualTo("gpt-6.3-astra");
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
    }
}
