package app.maltese.yuki.execution.browser;

import app.maltese.yuki.common.crypto.CredentialCipher;
import app.maltese.yuki.common.crypto.EncryptedSecret;
import app.maltese.yuki.domain.catalog.ModelCatalogRepository;
import app.maltese.yuki.domain.catalog.ModelPrice;
import app.maltese.yuki.domain.catalog.ModelProvider;
import app.maltese.yuki.domain.catalog.NewModelPrice;
import app.maltese.yuki.domain.catalog.NewModelProvider;
import app.maltese.yuki.domain.shared.RawJson;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class E2bTemplateAndCatalogConfigTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void checksCreatesStartsAndPollsE2bTemplateBuildOverRestApi() throws IOException {
        AtomicReference<JsonNode> createReq = new AtomicReference<>();
        AtomicReference<JsonNode> startReq = new AtomicReference<>();
        AtomicReference<String> seenApiKey = new AtomicReference<>();

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v2/templates/", ex -> {
            seenApiKey.set(ex.getRequestHeaders().getFirst("X-API-Key"));
            String path = ex.getRequestURI().getPath();
            if ("GET".equals(ex.getRequestMethod()) && path.endsWith("/missing-tpl")) {
                byte[] body = "{\"message\":\"not found\"}".getBytes(StandardCharsets.UTF_8);
                ex.sendResponseHeaders(404, body.length);
                ex.getResponseBody().write(body);
                ex.close();
                return;
            }
            if ("GET".equals(ex.getRequestMethod()) && path.endsWith("/ready-tpl")) {
                byte[] body = """
                        {
                          "templateID": "tpl_ready_1",
                          "buildID": "bld_1",
                          "buildStatus": "ready",
                          "cpuCount": 2,
                          "memoryMB": 2048,
                          "updatedAt": "2026-12-31T00:00:00Z"
                        }
                        """.getBytes(StandardCharsets.UTF_8);
                ex.sendResponseHeaders(200, body.length);
                ex.getResponseBody().write(body);
                ex.close();
                return;
            }
            if ("POST".equals(ex.getRequestMethod()) && path.contains("/builds/")) {
                byte[] reqBytes = ex.getRequestBody().readAllBytes();
                startReq.set(MAPPER.readTree(reqBytes));
                byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
                ex.sendResponseHeaders(202, body.length);
                ex.getResponseBody().write(body);
                ex.close();
                return;
            }
            ex.sendResponseHeaders(404, -1);
            ex.close();
        });
        server.createContext("/v3/templates", ex -> {
            byte[] reqBytes = ex.getRequestBody().readAllBytes();
            createReq.set(MAPPER.readTree(reqBytes));
            byte[] body = """
                    {
                      "templateID": "tpl_new_99",
                      "buildID": "bld_new_77",
                      "public": false
                    }
                    """.getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(202, body.length);
            ex.getResponseBody().write(body);
            ex.close();
        });
        server.createContext("/templates/", ex -> {
            byte[] body = """
                    {
                      "status": "ready",
                      "reason": null,
                      "logEntries": [
                        {"timestamp": 1700000001, "level": "info", "line": "Installing Chromium", "source": "persistent"}
                      ]
                    }
                    """.getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(200, body.length);
            ex.getResponseBody().write(body);
            ex.close();
        });
        server.start();
        try {
            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
            E2bHttpClient client = new E2bHttpClient(baseUrl, "e2b_test_secret", "e2b.app", null, MAPPER);

            E2bHttpClient.TemplateStatus missing = client.getTemplate("missing-tpl");
            assertThat(missing.exists()).isFalse();
            assertThat(missing.buildStatus()).isEqualTo("not_found");
            assertThat(seenApiKey.get()).isEqualTo("e2b_test_secret");

            E2bHttpClient.TemplateStatus ready = client.getTemplate("ready-tpl");
            assertThat(ready.exists()).isTrue();
            assertThat(ready.templateId()).isEqualTo("tpl_ready_1");
            assertThat(ready.buildStatus()).isEqualTo("ready");
            assertThat(ready.cpuCount()).isEqualTo(2);
            assertThat(ready.memoryMb()).isEqualTo(2048);

            // Build using default zero-GHCR spec (debian:bookworm-slim + steps starting as USER root)
            E2bBrowserTemplateSpec.BuildDefinition def = E2bBrowserTemplateSpec.buildDefinition("", "");
            assertThat(def.fromImage()).isEqualTo("debian:bookworm-slim");
            assertThat(def.steps()).isNotEmpty();
            assertThat(def.steps().getFirst().type()).isEqualTo("USER");
            assertThat(def.steps().getFirst().args()).containsExactly("root");
            assertThat(def.steps().stream()
                    .filter(step -> "RUN".equals(step.type()))
                    .flatMap(step -> step.args().stream())
                    .anyMatch(cmd -> cmd.contains("tigervnc-tools")))
                    .isTrue();

            E2bHttpClient.TemplateBuildRef created = client.createTemplateBuild("yuki-browser-v1", 2, 2048);
            assertThat(created.templateId()).isEqualTo("tpl_new_99");
            assertThat(created.buildId()).isEqualTo("bld_new_77");
            assertThat(createReq.get().path("name").asString()).isEqualTo("yuki-browser-v1");
            assertThat(createReq.get().path("cpuCount").asInt()).isEqualTo(2);
            assertThat(createReq.get().path("memoryMB").asInt()).isEqualTo(2048);

            client.startTemplateBuild(
                    created.templateId(),
                    created.buildId(),
                    def.fromImage(),
                    null,
                    def.steps(),
                    def.startCmd(),
                    def.readyCmd(),
                    false);
            assertThat(startReq.get().path("fromImage").asString()).isEqualTo("debian:bookworm-slim");
            assertThat(startReq.get().path("startCmd").asString()).isEqualTo(E2bBrowserTemplateSpec.START_CMD);
            assertThat(startReq.get().path("readyCmd").asString()).isEqualTo(E2bBrowserTemplateSpec.READY_CMD);
            assertThat(startReq.get().path("steps").size()).isGreaterThanOrEqualTo(6);

            E2bHttpClient.TemplateBuildStatus poll =
                    client.getTemplateBuildStatus(created.templateId(), created.buildId());
            assertThat(poll.status()).isEqualTo("ready");
            assertThat(poll.logEntries()).hasSize(1);
            assertThat(poll.logEntries().getFirst().message()).isEqualTo("Installing Chromium");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void catalogBrowserConfigSupplierHotReloadsFromSandboxProvider() {
        CredentialCipher cipher = CredentialCipher.fromBase64(
                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=", "v1");
        EncryptedSecret enc = cipher.encrypt("e2b_live_key_123");

        BrowserConfig base = new BrowserConfig(
                false, "e2b", "wss://yuki.maltese.app", "https://api.e2b.app", "",
                "yuki-browser-v1", "e2b.app", "http://127.0.0.1:6080", "", "yukivnc8",
                Duration.ofMinutes(15), Duration.ofMinutes(10), "", BrowserConfig.ResticConfig.DISABLED, false);

        AtomicReference<List<ModelProvider>> providersRef = new AtomicReference<>(List.of());
        ModelCatalogRepository catalog = new ModelCatalogRepository() {
            @Override
            public ModelProvider createProvider(NewModelProvider provider) {
                throw new UnsupportedOperationException();
            }

            @Override
            public Optional<ModelProvider> findProviderById(UUID id) {
                return providersRef.get().stream().filter(p -> p.id().equals(id)).findFirst();
            }

            @Override
            public List<ModelProvider> listEnabledProviders() {
                return providersRef.get().stream().filter(ModelProvider::enabled).toList();
            }

            @Override
            public List<ModelProvider> listAllProviders() {
                return providersRef.get();
            }

            @Override
            public ModelProvider updateProviderEnabled(UUID id, boolean enabled) {
                throw new UnsupportedOperationException();
            }

            @Override
            public ModelPrice createPrice(NewModelPrice price) {
                throw new UnsupportedOperationException();
            }

            @Override
            public Optional<ModelPrice> findActivePrice(String modelName, Instant asOf) {
                return Optional.empty();
            }
        };

        CatalogBrowserConfigSupplier supplier = new CatalogBrowserConfigSupplier(catalog, cipher, MAPPER, base);
        assertThat(supplier.get().enabled()).isFalse();

        ModelProvider e2b = new ModelProvider(
                UUID.randomUUID(), "E2B", "sandbox", "e2b", "https://api.e2b.app",
                enc.ciphertext(), "e2b_...123", enc.keyVersion(), 100, 10, true, 0, 0,
                new RawJson("{\"templateId\":\"custom-browser-v2\",\"sandboxDomain\":\"custom.e2b.dev\",\"sandboxTimeoutSeconds\":1200}"),
                true, Instant.now(), Instant.now());
        providersRef.set(List.of(e2b));

        BrowserConfig live = supplier.get();
        assertThat(live.enabled()).isTrue();
        assertThat(live.e2bApiKey()).isEqualTo("e2b_live_key_123");
        assertThat(live.e2bTemplateId()).isEqualTo("custom-browser-v2");
        assertThat(live.e2bSandboxDomain()).isEqualTo("custom.e2b.dev");
        assertThat(live.sandboxTimeout()).isEqualTo(Duration.ofSeconds(1200));
    }
}
