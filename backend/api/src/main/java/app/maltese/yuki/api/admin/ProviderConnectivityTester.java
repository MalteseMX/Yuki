package app.maltese.yuki.api.admin;

import app.maltese.yuki.common.crypto.CredentialCipher;
import app.maltese.yuki.common.crypto.EncryptedSecret;
import app.maltese.yuki.common.net.OutboundUrlGuard;
import app.maltese.yuki.domain.catalog.ModelProvider;
import app.maltese.yuki.execution.browser.CatalogBrowserConfigSupplier;
import app.maltese.yuki.execution.browser.E2bHttpClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;

/**
 * Executes admin-initiated connectivity probes against configured LLM or search providers.
 * Enforces http/https scheme validation and disables redirects.
 */
final class ProviderConnectivityTester {

    private static final Logger log = LoggerFactory.getLogger(ProviderConnectivityTester.class);

    private final CredentialCipher cipher;
    private final ObjectMapper mapper;
    private final HttpClient httpClient;

    ProviderConnectivityTester(CredentialCipher cipher, ObjectMapper mapper) {
        this.cipher = cipher;
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    AdminConsoleService.ProviderTestResult test(ModelProvider provider) {
        if (!provider.hasApiKey()) {
            return new AdminConsoleService.ProviderTestResult(false, 0, "API key is not configured", 0);
        }
        try {
            OutboundUrlGuard.validateHttpUri(provider.baseUrl(), true);
        } catch (IllegalArgumentException ex) {
            return new AdminConsoleService.ProviderTestResult(false, 0, ex.getMessage(), 0);
        }

        String rawKey;
        try {
            rawKey = cipher.decrypt(new EncryptedSecret(provider.apiKeyEnc(), provider.keyVersion()));
        } catch (RuntimeException ex) {
            log.warn("Failed to decrypt API key for provider {}: {}", provider.id(), ex.getMessage());
            return new AdminConsoleService.ProviderTestResult(false, 0, "Failed to decrypt API key", 0);
        }

        long start = System.nanoTime();
        try {
            if ("sandbox".equalsIgnoreCase(provider.category()) || "e2b".equalsIgnoreCase(provider.protocol())) {
                return probeSandboxProvider(provider, rawKey, start);
            }
            if ("search".equalsIgnoreCase(provider.category()) || "tavily".equalsIgnoreCase(provider.protocol())) {
                return probeSearchProvider(provider, rawKey, start);
            }
            return probeLlmProvider(provider, rawKey, start);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return new AdminConsoleService.ProviderTestResult(
                    false, (System.nanoTime() - start) / 1_000_000L, "timeout", 0);
        } catch (Exception ex) {
            return new AdminConsoleService.ProviderTestResult(
                    false, (System.nanoTime() - start) / 1_000_000L,
                    ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage(), 0);
        }
    }

    private AdminConsoleService.ProviderTestResult probeSandboxProvider(
            ModelProvider provider, String rawKey, long start) {
        String templateId = CatalogBrowserConfigSupplier.DEFAULT_E2B_TEMPLATE_ID;
        String sandboxDomain = CatalogBrowserConfigSupplier.DEFAULT_E2B_SANDBOX_DOMAIN;
        try {
            JsonNode extra = mapper.readTree(provider.extraConfig() == null ? "{}" : provider.extraConfig().raw());
            if (extra != null && extra.isObject()) {
                JsonNode t = extra.get("templateId");
                if (t != null && t.isString() && !t.asString().isBlank()) {
                    templateId = t.asString().trim();
                }
                JsonNode d = extra.get("sandboxDomain");
                if (d != null && d.isString() && !d.asString().isBlank()) {
                    sandboxDomain = d.asString().trim();
                }
            }
        } catch (RuntimeException ex) {
            log.debug("Failed to parse extraConfig for sandbox provider {}: {}", provider.id(), ex.getMessage());
        }
        E2bHttpClient client = new E2bHttpClient(provider.baseUrl(), rawKey, sandboxDomain, httpClient, mapper);
        E2bHttpClient.TemplateStatus tpl = client.getTemplate(templateId);
        long ms = (System.nanoTime() - start) / 1_000_000L;
        if (!tpl.exists()) {
            return new AdminConsoleService.ProviderTestResult(
                    false, ms, "E2B API key valid, but template not found: " + templateId, 0);
        }
        if ("error".equalsIgnoreCase(tpl.buildStatus())) {
            return new AdminConsoleService.ProviderTestResult(
                    false, ms, "E2B template last build failed: " + templateId, 0);
        }
        return new AdminConsoleService.ProviderTestResult(
                true, ms, "OK (template " + tpl.templateId() + ": " + tpl.buildStatus() + ")", 1);
    }

    private AdminConsoleService.ProviderTestResult probeSearchProvider(
            ModelProvider provider, String rawKey, long start) throws Exception {
        String endpoint = provider.baseUrl().replaceAll("/+$", "");
        if (!endpoint.endsWith("/search")) {
            endpoint = endpoint + "/search";
        }
        URI uri = OutboundUrlGuard.validateHttpUri(endpoint, true);
        String payload = mapper.writeValueAsString(Map.of(
                "api_key", rawKey,
                "query", "ping",
                "max_results", 1,
                "search_depth", "basic"));
        HttpRequest req = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofSeconds(12))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(payload))
                .build();
        HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
        long ms = (System.nanoTime() - start) / 1_000_000L;
        if (resp.statusCode() >= 200 && resp.statusCode() < 300) {
            return new AdminConsoleService.ProviderTestResult(true, ms, "OK", 0);
        }
        return new AdminConsoleService.ProviderTestResult(false, ms, "HTTP " + resp.statusCode(), 0);
    }

    private AdminConsoleService.ProviderTestResult probeLlmProvider(
            ModelProvider provider, String rawKey, long start) throws Exception {
        String endpoint = provider.baseUrl().replaceAll("/+$", "") + "/models";
        URI uri = OutboundUrlGuard.validateHttpUri(endpoint, true);
        HttpRequest req = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofSeconds(12))
                .header("Authorization", "Bearer " + rawKey)
                .GET()
                .build();
        HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
        long ms = (System.nanoTime() - start) / 1_000_000L;
        if (resp.statusCode() >= 200 && resp.statusCode() < 300) {
            int modelsFound = 0;
            try {
                JsonNode body = mapper.readTree(resp.body());
                if (body.has("data") && body.get("data").isArray()) {
                    modelsFound = body.get("data").size();
                }
            } catch (RuntimeException ex) {
                log.debug("Could not parse /models payload for provider {}: {}", provider.id(), ex.getMessage());
            }
            return new AdminConsoleService.ProviderTestResult(true, ms, "OK", modelsFound);
        }
        return new AdminConsoleService.ProviderTestResult(false, ms, "HTTP " + resp.statusCode(), 0);
    }
}
