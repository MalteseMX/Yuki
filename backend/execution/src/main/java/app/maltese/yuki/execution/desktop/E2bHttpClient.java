package app.maltese.yuki.execution.desktop;

import app.maltese.yuki.domain.desktop.DesktopProvider;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;

/**
 * Pure JDK {@link HttpClient} adapter for the E2B Sandbox Control Plane REST API and per-sandbox {@code envd} API.
 */
public final class E2bHttpClient {

    public record SandboxHandle(
            String sandboxId,
            String templateId,
            String envdAccessToken,
            String domain
    ) {
    }

    private final String apiBaseUrl;
    private final String apiKey;
    private final String sandboxDomain;
    private final Function<String, String> envdBaseUrlResolver;
    private final HttpClient httpClient;
    private final ObjectMapper mapper;

    public E2bHttpClient(
            String apiBaseUrl,
            String apiKey,
            String sandboxDomain,
            HttpClient httpClient,
            ObjectMapper mapper) {
        this(apiBaseUrl, apiKey, sandboxDomain,
                id -> "https://49983-" + id + "." + sandboxDomain,
                httpClient, mapper);
    }

    public E2bHttpClient(
            String apiBaseUrl,
            String apiKey,
            String sandboxDomain,
            Function<String, String> envdBaseUrlResolver,
            HttpClient httpClient,
            ObjectMapper mapper) {
        this.apiBaseUrl = stripTrailingSlash(DomainPreconditions.requireNonBlank(apiBaseUrl, "apiBaseUrl"));
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.sandboxDomain = (sandboxDomain == null || sandboxDomain.isBlank()) ? "e2b.app" : sandboxDomain.trim();
        this.envdBaseUrlResolver = envdBaseUrlResolver == null
                ? id -> "https://49983-" + id + "." + this.sandboxDomain
                : envdBaseUrlResolver;
        this.httpClient = httpClient == null
                ? HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build()
                : httpClient;
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
    }

    public SandboxHandle createSandbox(
            String templateId,
            int timeoutSeconds,
            Map<String, String> envVars,
            Map<String, String> metadata) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("templateID", templateId);
        body.put("timeout", Math.max(60, timeoutSeconds));
        if (envVars != null && !envVars.isEmpty()) {
            body.put("envVars", envVars);
        }
        if (metadata != null && !metadata.isEmpty()) {
            body.put("metadata", metadata);
        }
        JsonNode resp = sendControlJson("POST", "/sandboxes", body, Duration.ofSeconds(60));
        return parseSandboxHandle(resp, templateId);
    }

    public SandboxHandle resumeSandbox(String sandboxId, int timeoutSeconds) {
        Map<String, Object> body = Map.of("timeout", Math.max(60, timeoutSeconds));
        JsonNode resp = sendControlJson("POST", "/sandboxes/" + encode(sandboxId) + "/resume", body, Duration.ofSeconds(45));
        return parseSandboxHandle(resp, "");
    }

    public void pauseSandbox(String sandboxId) {
        sendControlJson("POST", "/sandboxes/" + encode(sandboxId) + "/pause", Map.of(), Duration.ofSeconds(60));
    }

    public void destroySandbox(String sandboxId) {
        sendControlJson("DELETE", "/sandboxes/" + encode(sandboxId), null, Duration.ofSeconds(30));
    }

    public void extendTimeout(String sandboxId, int timeoutSeconds) {
        sendControlJson(
                "POST",
                "/sandboxes/" + encode(sandboxId) + "/timeout",
                Map.of("timeout", Math.max(60, timeoutSeconds)),
                Duration.ofSeconds(15));
    }

    public DesktopProvider.ExecResult execCommand(
            String sandboxId,
            String envdToken,
            String command,
            Map<String, String> env,
            int timeoutSeconds) {
        String envdBase = stripTrailingSlash(envdBaseUrlResolver.apply(sandboxId));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("cmd", "/bin/bash");
        body.put("args", java.util.List.of("-lc", command));
        if (env != null && !env.isEmpty()) {
            body.put("envs", env);
        }
        int boundedTimeout = Math.max(5, Math.min(300, timeoutSeconds));
        body.put("timeoutSec", boundedTimeout);

        HttpRequest.Builder req = HttpRequest.newBuilder()
                .uri(URI.create(envdBase + "/process/exec"))
                .timeout(Duration.ofSeconds(boundedTimeout + 10L))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body), StandardCharsets.UTF_8));
        applyEnvdAuth(req, envdToken);

        HttpResponse<String> resp = send(req.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
            throw new IllegalStateException("E2B envd exec failed HTTP " + resp.statusCode() + ": " + resp.body());
        }
        JsonNode root = parseJsonOrEmpty(resp.body());
        int exitCode = root.has("exitCode") ? root.get("exitCode").asInt(0)
                : (root.has("exit_code") ? root.get("exit_code").asInt(0) : 0);
        String stdout = root.has("stdout") && !root.get("stdout").isNull() ? root.get("stdout").asString() : "";
        String stderr = root.has("stderr") && !root.get("stderr").isNull() ? root.get("stderr").asString() : "";
        return new DesktopProvider.ExecResult(exitCode, stdout, stderr);
    }

    public void writeFile(String sandboxId, String envdToken, String remotePath, byte[] bytes) {
        String envdBase = stripTrailingSlash(envdBaseUrlResolver.apply(sandboxId));
        String encodedPath = URLEncoder.encode(remotePath, StandardCharsets.UTF_8);
        HttpRequest.Builder req = HttpRequest.newBuilder()
                .uri(URI.create(envdBase + "/files?path=" + encodedPath))
                .timeout(Duration.ofSeconds(30))
                .header("Content-Type", "application/octet-stream")
                .POST(HttpRequest.BodyPublishers.ofByteArray(bytes == null ? new byte[0] : bytes));
        applyEnvdAuth(req, envdToken);

        HttpResponse<String> resp = send(req.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
            throw new IllegalStateException("E2B envd writeFile failed HTTP " + resp.statusCode() + ": " + resp.body());
        }
    }

    public byte[] readFile(String sandboxId, String envdToken, String remotePath) {
        String envdBase = stripTrailingSlash(envdBaseUrlResolver.apply(sandboxId));
        String encodedPath = URLEncoder.encode(remotePath, StandardCharsets.UTF_8);
        HttpRequest.Builder req = HttpRequest.newBuilder()
                .uri(URI.create(envdBase + "/files?path=" + encodedPath))
                .timeout(Duration.ofSeconds(30))
                .GET();
        applyEnvdAuth(req, envdToken);

        HttpResponse<byte[]> resp = send(req.build(), HttpResponse.BodyHandlers.ofByteArray());
        if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
            throw new IllegalStateException("E2B envd readFile failed HTTP " + resp.statusCode());
        }
        return resp.body();
    }

    private JsonNode sendControlJson(String method, String path, Object body, Duration timeout) {
        HttpRequest.Builder req = HttpRequest.newBuilder()
                .uri(URI.create(apiBaseUrl + path))
                .timeout(timeout)
                .header("Accept", "application/json");
        if (!apiKey.isEmpty()) {
            req.header("X-API-Key", apiKey);
        }
        if (body != null) {
            req.header("Content-Type", "application/json");
            req.method(method, HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body), StandardCharsets.UTF_8));
        } else {
            req.method(method, HttpRequest.BodyPublishers.noBody());
        }

        HttpResponse<String> resp = send(req.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
            throw new IllegalStateException("E2B API " + method + " " + path + " failed HTTP "
                    + resp.statusCode() + ": " + resp.body());
        }
        return parseJsonOrEmpty(resp.body());
    }

    private SandboxHandle parseSandboxHandle(JsonNode node, String fallbackTemplateId) {
        String id = firstText(node, "sandboxID", "sandboxId", "id");
        if (id.isBlank()) {
            throw new IllegalStateException("E2B response missing sandboxID: " + node);
        }
        String tpl = firstText(node, "templateID", "templateId");
        if (tpl.isBlank()) {
            tpl = fallbackTemplateId == null ? "" : fallbackTemplateId;
        }
        String envdToken = firstText(node, "envdAccessToken", "envdToken", "accessToken");
        String domain = firstText(node, "domain");
        if (domain.isBlank()) {
            domain = sandboxDomain;
        }
        return new SandboxHandle(id, tpl, envdToken, domain);
    }

    private static void applyEnvdAuth(HttpRequest.Builder req, String envdToken) {
        if (envdToken != null && !envdToken.isBlank()) {
            req.header("X-Access-Token", envdToken);
        }
    }

    private <T> HttpResponse<T> send(HttpRequest req, HttpResponse.BodyHandler<T> handler) {
        try {
            return httpClient.send(req, handler);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("E2B HTTP call interrupted", ex);
        } catch (IOException ex) {
            throw new IllegalStateException("E2B HTTP call failed: " + ex.getMessage(), ex);
        }
    }

    private JsonNode parseJsonOrEmpty(String raw) {
        if (raw == null || raw.isBlank()) {
            return mapper.createObjectNode();
        }
        try {
            return mapper.readTree(raw);
        } catch (RuntimeException ex) {
            return mapper.createObjectNode();
        }
    }

    private static String firstText(JsonNode node, String... keys) {
        if (node == null || !node.isObject()) {
            return "";
        }
        for (String key : keys) {
            JsonNode v = node.get(key);
            if (v != null && !v.isNull() && !v.asString().isBlank()) {
                return v.asString().trim();
            }
        }
        return "";
    }

    private static String encode(String segment) {
        return URLEncoder.encode(segment, StandardCharsets.UTF_8);
    }

    private static String stripTrailingSlash(String url) {
        String s = url;
        while (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }
}
