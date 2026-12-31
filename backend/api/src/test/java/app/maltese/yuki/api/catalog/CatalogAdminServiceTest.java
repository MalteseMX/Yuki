package app.maltese.yuki.api.catalog;

import app.maltese.yuki.api.admin.AdminConsoleService;
import app.maltese.yuki.api.error.ApiException;
import app.maltese.yuki.common.crypto.CredentialCipher;
import app.maltese.yuki.domain.admin.AdminConsoleRepository;
import app.maltese.yuki.domain.audit.AuditEventRepository;
import app.maltese.yuki.domain.audit.NewAuditEvent;
import app.maltese.yuki.domain.catalog.ModelCatalogRepository;
import app.maltese.yuki.domain.catalog.ModelPrice;
import app.maltese.yuki.domain.catalog.ModelProvider;
import app.maltese.yuki.domain.catalog.NewProviderModel;
import app.maltese.yuki.domain.catalog.ProviderModel;
import app.maltese.yuki.domain.shared.RawJson;
import app.maltese.yuki.runtime.cache.CachedModelCatalogRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CatalogAdminServiceTest {

    @Test
    void recordsAdminAuditLogsForCreateToggleProviderAndCreatePrice() {
        UUID adminId = UUID.randomUUID();
        UUID providerId = UUID.randomUUID();
        ModelCatalogRepository catalog = mock(ModelCatalogRepository.class);
        AdminConsoleService adminConsoleService = mock(AdminConsoleService.class);
        AuditEventRepository auditRepo = mock(AuditEventRepository.class);
        CredentialCipher cipher = CredentialCipher.fromBase64(
                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=", "v1");
        ObjectMapper mapper = new ObjectMapper();

        ModelProvider savedProvider = new ModelProvider(
                providerId, "OpenAI", "llm", "openai_responses", "https://api.openai.com/v1",
                "enc", "sk-...1234", "v1", 100, 1, true, 60, 100_000L,
                RawJson.EMPTY_OBJECT, true, Instant.now(), Instant.now());
        when(catalog.createProvider(any())).thenReturn(savedProvider);
        when(catalog.updateProviderEnabled(providerId, false)).thenReturn(savedProvider);
        when(catalog.listModels(providerId, null, false)).thenReturn(List.of());
        when(catalog.createPrice(any())).thenReturn(new ModelPrice(
                UUID.randomUUID(), "gpt-5.4", 2_000_000, 500_000, 8_000_000, Instant.now(), Instant.now()));

        CatalogAdminService service = new CatalogAdminService(
                catalog, cipher, adminConsoleService, auditRepo, mapper);

        service.createProvider(adminId, new ProviderAdminController.CreateProviderRequest(
                "OpenAI", "llm", "openai_responses", "https://api.openai.com/v1",
                "sk-test-12345678", 100, 1, true, 60, 100_000L, null, true));
        service.toggleProvider(adminId, providerId, false);
        service.createPrice(adminId, new ProviderAdminController.CreatePriceRequest(
                "gpt-5.4", 2_000_000, 500_000, 8_000_000, Instant.now()));

        ArgumentCaptor<NewAuditEvent> captor = ArgumentCaptor.forClass(NewAuditEvent.class);
        verify(auditRepo, times(3)).record(captor.capture());
        assertThat(captor.getAllValues().stream().map(NewAuditEvent::action))
                .containsExactly("provider_create", "provider_toggle", "price_create");
    }

    @Test
    void persistsModelMetadataObjectAndRejectsNonObjectMetadata() {
        UUID adminId = UUID.randomUUID();
        UUID providerId = UUID.randomUUID();
        UUID modelPk = UUID.randomUUID();
        ModelCatalogRepository catalog = mock(ModelCatalogRepository.class);
        AuditEventRepository auditRepo = mock(AuditEventRepository.class);
        CredentialCipher cipher = CredentialCipher.fromBase64(
                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=", "v1");
        ObjectMapper mapper = new ObjectMapper();
        CachedModelCatalogRepository cachedCatalog =
                new CachedModelCatalogRepository(catalog, null, Duration.ofMinutes(5), Duration.ofMinutes(5));
        AdminConsoleService adminConsoleService = new AdminConsoleService(
                mock(AdminConsoleRepository.class), null, auditRepo, null, cachedCatalog, null, null, mapper);

        ModelProvider openRouter = new ModelProvider(
                providerId, "OpenRouter", "llm", "openai_responses", "https://openrouter.ai/api/v1",
                "enc", "sk-or-...1234", "v1", 100, 1, true, 60, 100_000L,
                RawJson.EMPTY_OBJECT, true, Instant.now(), Instant.now());
        when(catalog.findProviderById(providerId)).thenReturn(Optional.of(openRouter));

        RawJson expectedMeta = new RawJson("{\"provider\":{\"only\":[\"anthropic\"],\"allow_fallbacks\":false}}");
        ProviderModel created = new ProviderModel(
                modelPk, providerId, "OpenRouter", "anthropic/claude-sonnet-4.6", "Claude Sonnet 4.6", "chat",
                200_000, 16_384, 0, true, true, "medium", false, true, 0,
                expectedMeta, Instant.now(), Instant.now());
        when(catalog.createModel(any(NewProviderModel.class))).thenReturn(created);
        when(catalog.listModels(null, "chat", true)).thenReturn(List.of(created));

        CatalogAdminService service = new CatalogAdminService(
                catalog, cipher, adminConsoleService, auditRepo, mapper);

        JsonNode metaNode = mapper.readTree("{\"provider\":{\"only\":[\"anthropic\"],\"allow_fallbacks\":false}}");
        ProviderAdminController.ModelView adminView = service.createModel(
                adminId,
                new ProviderAdminController.UpsertModelRequest(
                        providerId, "anthropic/claude-sonnet-4.6", "Claude Sonnet 4.6", "chat",
                        200_000, 16_384, 0, true, true, "medium", false, true, 0, metaNode));

        ArgumentCaptor<NewProviderModel> modelCaptor = ArgumentCaptor.forClass(NewProviderModel.class);
        verify(catalog).createModel(modelCaptor.capture());
        assertThat(modelCaptor.getValue().metadata().raw())
                .contains("\"only\":[\"anthropic\"]")
                .contains("\"allow_fallbacks\":false");
        assertThat(adminView.metadata().path("provider").path("only").get(0).asString()).isEqualTo("anthropic");
        assertThat(adminView.metadata().path("provider").path("allow_fallbacks").asBoolean()).isFalse();

        // Public view intentionally omits internal routing metadata
        List<ProviderAdminController.PublicModelView> publicViews = service.listPublicModels("chat");
        assertThat(publicViews).hasSize(1);
        assertThat(publicViews.getFirst().modelId()).isEqualTo("anthropic/claude-sonnet-4.6");

        // Non-object metadata (e.g. JSON array) is rejected with VALIDATION_ERROR
        JsonNode invalidArray = mapper.readTree("[\"anthropic\"]");
        assertThatThrownBy(() -> service.createModel(
                adminId,
                new ProviderAdminController.UpsertModelRequest(
                        providerId, "anthropic/claude-sonnet-4.6", "Claude Sonnet 4.6", "chat",
                        200_000, 16_384, 0, true, true, "medium", false, true, 0, invalidArray)))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("metadata must be a JSON object");
    }

    @Test
    void checksAndTriggersSandboxTemplateBuildWithAuditLog() throws Exception {
        UUID adminId = UUID.randomUUID();
        UUID providerId = UUID.randomUUID();
        ModelCatalogRepository catalog = mock(ModelCatalogRepository.class);
        AdminConsoleService adminConsoleService = mock(AdminConsoleService.class);
        AuditEventRepository auditRepo = mock(AuditEventRepository.class);
        CredentialCipher cipher = CredentialCipher.fromBase64(
                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=", "v1");
        ObjectMapper mapper = new ObjectMapper();

        com.sun.net.httpserver.HttpServer server =
                com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v2/templates/", ex -> {
            if ("GET".equals(ex.getRequestMethod())) {
                byte[] b = "{\"message\":\"not found\"}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
                ex.sendResponseHeaders(404, b.length);
                ex.getResponseBody().write(b);
            } else {
                byte[] b = "{}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
                ex.sendResponseHeaders(202, b.length);
                ex.getResponseBody().write(b);
            }
            ex.close();
        });
        server.createContext("/v3/templates", ex -> {
            byte[] b = "{\"templateID\":\"tpl-1\",\"buildID\":\"bld-1\"}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            ex.sendResponseHeaders(202, b.length);
            ex.getResponseBody().write(b);
            ex.close();
        });
        server.start();
        try {
            var enc = cipher.encrypt("e2b_admin_key");
            ModelProvider e2b = new ModelProvider(
                    providerId, "E2B", "sandbox", "e2b",
                    "http://127.0.0.1:" + server.getAddress().getPort(),
                    enc.ciphertext(), "e2b_...key", enc.keyVersion(), 100, 10, true, 0, 0,
                    new RawJson("{\"templateId\":\"yuki-browser-v1\",\"cpuCount\":2,\"memoryMB\":2048}"),
                    true, Instant.now(), Instant.now());
            when(catalog.findProviderById(providerId)).thenReturn(Optional.of(e2b));

            CatalogAdminService service = new CatalogAdminService(
                    catalog, cipher, adminConsoleService, auditRepo, mapper);

            ProviderAdminController.SandboxTemplateStatusView status = service.checkSandboxTemplate(providerId);
            assertThat(status.exists()).isFalse();
            assertThat(status.buildStatus()).isEqualTo("not_found");

            ProviderAdminController.SandboxTemplateBuildRefView build =
                    service.buildSandboxTemplate(adminId, providerId, null);
            assertThat(build.templateId()).isEqualTo("tpl-1");
            assertThat(build.buildId()).isEqualTo("bld-1");
            assertThat(build.fromImage()).isEqualTo("debian:bookworm-slim");
            assertThat(build.usedCustomImage()).isFalse();

            ArgumentCaptor<NewAuditEvent> auditCaptor = ArgumentCaptor.forClass(NewAuditEvent.class);
            verify(auditRepo).record(auditCaptor.capture());
            assertThat(auditCaptor.getValue().action()).isEqualTo("sandbox_template_build");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void parsesOpenRouterAndOpenAiUpstreamModelsWithCapabilitiesAndPricing() {
        ObjectMapper mapper = new ObjectMapper();
        String json = """
                {
                  "data": [
                    {
                      "id": "anthropic/claude-sonnet-4",
                      "name": "Anthropic: Claude Sonnet 4",
                      "context_length": 200000,
                      "top_provider": { "max_completion_tokens": 64000 },
                      "architecture": { "input_modalities": ["text", "image"], "output_modalities": ["text"] },
                      "supported_parameters": ["temperature", "reasoning"],
                      "pricing": { "prompt": "0.000003", "input_cache_read": "0.0000003", "completion": "0.000015" }
                    },
                    {
                      "id": "qwen/qwen3-embedding-8b",
                      "context_length": 32768,
                      "architecture": { "input_modalities": ["text"], "output_modalities": ["embeddings"] },
                      "pricing": { "prompt": "0.00000005", "completion": "0" }
                    }
                  ]
                }
                """;
        List<ProviderAdminController.UpstreamModelView> parsed =
                CatalogAdminService.parseUpstreamModelsJson(json, mapper);
        assertThat(parsed).hasSize(2);
        var claude = parsed.get(0);
        assertThat(claude.modelId()).isEqualTo("anthropic/claude-sonnet-4");
        assertThat(claude.displayName()).isEqualTo("Anthropic: Claude Sonnet 4");
        assertThat(claude.modelType()).isEqualTo("chat");
        assertThat(claude.maxInputTokens()).isEqualTo(200_000);
        assertThat(claude.maxOutputTokens()).isEqualTo(64_000);
        assertThat(claude.supportsVision()).isTrue();
        assertThat(claude.supportsReasoning()).isTrue();
        assertThat(claude.inputUsdPer1M()).isEqualTo(3.0);
        assertThat(claude.cachedInputUsdPer1M()).isEqualTo(0.3);
        assertThat(claude.outputUsdPer1M()).isEqualTo(15.0);

        var emb = parsed.get(1);
        assertThat(emb.modelId()).isEqualTo("qwen/qwen3-embedding-8b");
        assertThat(emb.displayName()).isEqualTo("qwen/qwen3-embedding-8b");
        assertThat(emb.modelType()).isEqualTo("embedding");
        assertThat(emb.inputUsdPer1M()).isEqualTo(0.05);
    }

    @Test
    void autoBindsRoleDefaultSlotsWhenEnablingFirstChatAndEmbeddingModels() {
        UUID adminId = UUID.randomUUID();
        UUID providerId = UUID.randomUUID();
        ModelCatalogRepository catalog = mock(ModelCatalogRepository.class);
        AuditEventRepository auditRepo = mock(AuditEventRepository.class);
        app.maltese.yuki.domain.settings.SystemSettingsRepository settingsRepo =
                mock(app.maltese.yuki.domain.settings.SystemSettingsRepository.class);
        ObjectMapper mapper = new ObjectMapper();
        CachedModelCatalogRepository cachedCatalog =
                new CachedModelCatalogRepository(catalog, null, Duration.ofMinutes(5), Duration.ofMinutes(5));
        when(settingsRepo.load()).thenReturn(app.maltese.yuki.domain.settings.SystemSettings.DEFAULTS);

        ProviderModel chatModel = new ProviderModel(
                UUID.randomUUID(), providerId, "OpenRouter", "anthropic/claude-sonnet-4", "Claude Sonnet 4",
                "chat", 200_000, 64_000, 0, true, true, "medium", false, true, 10,
                RawJson.EMPTY_OBJECT, Instant.now(), Instant.now());
        when(catalog.createModel(any())).thenReturn(chatModel);
        when(catalog.listModels(null, "chat", true)).thenReturn(List.of(chatModel));

        AdminConsoleService adminConsole = new AdminConsoleService(
                mock(AdminConsoleRepository.class), null, auditRepo, null, cachedCatalog, settingsRepo, null, null, mapper);

        adminConsole.createModel(adminId, providerId, "anthropic/claude-sonnet-4", "Claude Sonnet 4",
                "chat", 200_000, 64_000, 0, true, true, "medium", false, true, 10, null);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<java.util.Map<String, String>> captor = ArgumentCaptor.forClass(java.util.Map.class);
        verify(settingsRepo).upsert(captor.capture(), org.mockito.ArgumentMatchers.eq(adminId));
        assertThat(captor.getValue())
                .containsEntry("defaultModel", "\"anthropic/claude-sonnet-4\"")
                .containsEntry("reviewerModel", "\"anthropic/claude-sonnet-4\"")
                .containsEntry("compactModel", "\"anthropic/claude-sonnet-4\"");
    }
}
