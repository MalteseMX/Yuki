package app.maltese.yuki.execution.browser;

import app.maltese.yuki.domain.browser.BrowserProvider;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Pure JDK {@link HttpClient} adapter for the E2B Sandbox Control Plane REST API, Template Build v2/v3
 * REST API, and per-sandbox {@code envd} ConnectRPC API (used for lifecycle, VNC/token setup, and Restic backup/restore).
 */
public final class E2bHttpClient {

    private static final String ENVD_USER = "user";
    private static final String ENVD_BASIC_AUTH = "Basic "
            + Base64.getEncoder().encodeToString((ENVD_USER + ":").getBytes(StandardCharsets.UTF_8));

    public record SandboxHandle(
            String sandboxId,
            String templateId,
            String envdAccessToken,
            String trafficAccessToken,
            String domain
    ) {
    }

    public record TemplateStatus(
            boolean exists,
            String templateId,
            String buildId,
            String buildStatus,
            int cpuCount,
            int memoryMb,
            String updatedAt,
            String message
    ) {
    }

    public record TemplateBuildRef(
            String templateId,
            String buildId,
            String status
    ) {
    }

    public record TemplateBuildLogEntry(
            long timestamp,
            String level,
            String message,
            String source
    ) {
    }

    public record TemplateBuildStatus(
            String templateId,
            String buildId,
            String status,
            String reason,
            List<TemplateBuildLogEntry> logEntries
    ) {
    }

    public record TemplateBuildStep(
            String type,
            List<String> args,
            boolean force
    ) {
    }

    public record RegistryCredentials(
            String username,
            String password
    ) {
        public boolean isConfigured() {
            return username != null && !username.isBlank() && password != null && !password.isBlank();
        }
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

    /**
     * Checks whether a sandbox template exists and inspects its latest build status via
     * {@code GET /v2/templates/{templateID}}. Returns {@code exists=false} on HTTP 404.
     */
    public TemplateStatus getTemplate(String templateId) {
        DomainPreconditions.requireNonBlank(templateId, "templateId");
        HttpResponse<String> resp = sendControlRaw(
                "GET", "/v2/templates/" + encode(templateId.trim()), null, Duration.ofSeconds(20));
        if (resp.statusCode() == 404) {
            return new TemplateStatus(false, templateId.trim(), "", "not_found", 0, 0, "", "Template not found");
        }
        if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
            throw new IllegalStateException("E2B API GET /v2/templates/" + templateId + " failed HTTP "
                    + resp.statusCode() + ": " + resp.body());
        }
        JsonNode node = parseJsonOrEmpty(resp.body());
        String resolvedId = firstText(node, "templateID", "templateId", "id");
        if (resolvedId.isBlank()) {
            resolvedId = templateId.trim();
        }
        String buildId = firstText(node, "buildID", "buildId");
        String buildStatus = firstText(node, "buildStatus", "status");
        int cpu = node.path("cpuCount").asInt(0);
        int mem = node.path("memoryMB").asInt(0);
        String updatedAt = firstText(node, "updatedAt", "createdAt");

        JsonNode builds = node.path("builds");
        if (builds.isArray() && !builds.isEmpty()) {
            JsonNode latest = builds.get(0);
            if (buildId.isBlank()) {
                buildId = firstText(latest, "buildID", "buildId", "id");
            }
            if (buildStatus.isBlank()) {
                buildStatus = firstText(latest, "status");
            }
            if (cpu <= 0) {
                cpu = latest.path("cpuCount").asInt(0);
            }
            if (mem <= 0) {
                mem = latest.path("memoryMB").asInt(0);
            }
            if (updatedAt.isBlank()) {
                updatedAt = firstText(latest, "finishedAt", "updatedAt", "createdAt");
            }
        }
        if (buildStatus.isBlank()) {
            buildStatus = "ready";
        }
        return new TemplateStatus(true, resolvedId, buildId, buildStatus, cpu, mem, updatedAt, "OK");
    }

    /**
     * Registers a template build slot via {@code POST /v3/templates} and returns its {@code templateID} &amp; {@code buildID}.
     */
    public TemplateBuildRef createTemplateBuild(String name, int cpuCount, int memoryMb) {
        DomainPreconditions.requireNonBlank(name, "name");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name.trim());
        body.put("cpuCount", Math.max(1, cpuCount));
        body.put("memoryMB", Math.max(512, memoryMb));
        JsonNode resp = sendControlJson("POST", "/v3/templates", body, Duration.ofSeconds(30));
        String tplId = firstText(resp, "templateID", "templateId", "id");
        String buildId = firstText(resp, "buildID", "buildId");
        if (tplId.isBlank() || buildId.isBlank()) {
            throw new IllegalStateException("E2B POST /v3/templates response missing templateID/buildID: " + resp);
        }
        return new TemplateBuildRef(tplId, buildId, "waiting");
    }

    /**
     * Triggers an asynchronous E2B Build System 2.0 build via {@code POST /v2/templates/{templateID}/builds/{buildID}}.
     */
    public void startTemplateBuild(
            String templateId,
            String buildId,
            String fromImage,
            RegistryCredentials registry,
            List<TemplateBuildStep> steps,
            String startCmd,
            String readyCmd,
            boolean force) {
        DomainPreconditions.requireNonBlank(templateId, "templateId");
        DomainPreconditions.requireNonBlank(buildId, "buildId");
        DomainPreconditions.requireNonBlank(fromImage, "fromImage");

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("fromImage", fromImage.trim());
        if (registry != null && registry.isConfigured()) {
            Map<String, Object> regObj = new LinkedHashMap<>();
            regObj.put("type", "registry");
            regObj.put("username", registry.username().trim());
            regObj.put("password", registry.password().trim());
            body.put("fromImageRegistry", regObj);
        }
        body.put("force", force);
        List<Map<String, Object>> serializedSteps = new ArrayList<>();
        if (steps != null) {
            for (TemplateBuildStep s : steps) {
                Map<String, Object> stepMap = new LinkedHashMap<>();
                stepMap.put("type", s.type());
                stepMap.put("args", s.args() == null ? List.of() : s.args());
                if (s.force()) {
                    stepMap.put("force", true);
                }
                serializedSteps.add(stepMap);
            }
        }
        body.put("steps", serializedSteps);
        if (startCmd != null && !startCmd.isBlank()) {
            body.put("startCmd", startCmd.trim());
        }
        if (readyCmd != null && !readyCmd.isBlank()) {
            body.put("readyCmd", readyCmd.trim());
        }

        sendControlJson(
                "POST",
                "/v2/templates/" + encode(templateId.trim()) + "/builds/" + encode(buildId.trim()),
                body,
                Duration.ofSeconds(45));
    }

    /**
     * Polls the current state and incremental logs of a template build via
     * {@code GET /templates/{templateID}/builds/{buildID}/status}.
     */
    public TemplateBuildStatus getTemplateBuildStatus(String templateId, String buildId) {
        DomainPreconditions.requireNonBlank(templateId, "templateId");
        DomainPreconditions.requireNonBlank(buildId, "buildId");
        JsonNode node = sendControlJson(
                "GET",
                "/templates/" + encode(templateId.trim()) + "/builds/" + encode(buildId.trim()) + "/status",
                null,
                Duration.ofSeconds(20));
        String status = firstText(node, "status");
        if (status.isBlank()) {
            status = "building";
        }
        String reason = "";
        JsonNode reasonNode = node.get("reason");
        if (reasonNode != null && !reasonNode.isNull()) {
            if (reasonNode.isString()) {
                reason = reasonNode.asString().trim();
            } else if (reasonNode.isObject()) {
                reason = firstText(reasonNode, "message", "step");
                if (reason.isBlank()) {
                    reason = reasonNode.toString();
                }
            }
        }

        List<TemplateBuildLogEntry> entries = new ArrayList<>();
        JsonNode logEntries = node.get("logEntries");
        if (logEntries != null && logEntries.isArray()) {
            for (JsonNode entry : logEntries) {
                long ts = entry.path("timestamp").asLong(0L);
                String level = firstText(entry, "level");
                String msg = firstText(entry, "message", "line");
                String src = firstText(entry, "source");
                if (!msg.isBlank()) {
                    entries.add(new TemplateBuildLogEntry(ts, level.isBlank() ? "info" : level, msg, src));
                }
            }
        } else {
            JsonNode logs = node.get("logs");
            if (logs != null && logs.isArray()) {
                for (JsonNode line : logs) {
                    if (line.isString() && !line.asString().isBlank()) {
                        entries.add(new TemplateBuildLogEntry(0L, "info", line.asString(), ""));
                    }
                }
            }
        }
        return new TemplateBuildStatus(templateId.trim(), buildId.trim(), status, reason, List.copyOf(entries));
    }

    /**
     * Executes an administrative command inside the E2B VM via {@code envd} ConnectRPC
     * {@code POST /process.Process/Start} (used for VNC password setup &amp; Restic backup/restore).
     */
    public BrowserProvider.ShellResult execCommand(
            String sandboxId,
            String envdToken,
            String command,
            Map<String, String> env,
            int timeoutSeconds) {
        String envdBase = stripTrailingSlash(envdBaseUrlResolver.apply(sandboxId));
        Map<String, Object> process = new LinkedHashMap<>();
        process.put("cmd", "/bin/bash");
        process.put("args", List.of("-lc", command));
        if (env != null && !env.isEmpty()) {
            process.put("envs", env);
        }
        Map<String, Object> payload = Map.of("process", process);
        byte[] jsonBytes = mapper.writeValueAsString(payload).getBytes(StandardCharsets.UTF_8);
        byte[] framed = encodeConnectEnvelope((byte) 0, jsonBytes);

        int boundedTimeout = Math.max(5, Math.min(300, timeoutSeconds));
        HttpRequest.Builder req = HttpRequest.newBuilder()
                .uri(URI.create(envdBase + "/process.Process/Start"))
                .timeout(Duration.ofSeconds(boundedTimeout + 10L))
                .header("Content-Type", "application/connect+json")
                .header("Connect-Protocol-Version", "1")
                .header("Connect-Timeout-Ms", String.valueOf(boundedTimeout * 1000L))
                .POST(HttpRequest.BodyPublishers.ofByteArray(framed));
        applyEnvdAuth(req, envdToken);

        HttpResponse<byte[]> resp = send(req.build(), HttpResponse.BodyHandlers.ofByteArray());
        if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
            throw new IllegalStateException("E2B envd exec failed HTTP " + resp.statusCode() + ": "
                    + new String(resp.body(), StandardCharsets.UTF_8));
        }
        return parseConnectProcessStream(resp.body());
    }

    private BrowserProvider.ShellResult parseConnectProcessStream(byte[] raw) {
        if (raw == null || raw.length == 0) {
            return new BrowserProvider.ShellResult(0, "", "");
        }
        StringBuilder stdout = new StringBuilder();
        StringBuilder stderr = new StringBuilder();
        int exitCode = 0;

        int offset = 0;
        while (offset + 5 <= raw.length) {
            byte flags = raw[offset];
            int length = ByteBuffer.wrap(raw, offset + 1, 4).getInt();
            offset += 5;
            if (length < 0 || offset + length > raw.length) {
                break;
            }
            String frameJson = new String(raw, offset, length, StandardCharsets.UTF_8);
            offset += length;
            JsonNode frame = parseJsonOrEmpty(frameJson);
            if ((flags & 0x02) != 0) {
                if (frame.has("error") && !frame.get("error").isNull()) {
                    String errMsg = frame.get("error").path("message").asString(frame.get("error").toString());
                    if (!errMsg.isBlank()) {
                        stderr.append(errMsg);
                        if (exitCode == 0) {
                            exitCode = 1;
                        }
                    }
                }
                continue;
            }
            JsonNode event = frame.path("event");
            JsonNode data = event.path("data");
            if (data.isObject()) {
                if (data.has("stdout") && !data.get("stdout").isNull()) {
                    stdout.append(decodeBase64Utf8(data.get("stdout").asString()));
                }
                if (data.has("stderr") && !data.get("stderr").isNull()) {
                    stderr.append(decodeBase64Utf8(data.get("stderr").asString()));
                }
            }
            JsonNode end = event.path("end");
            if (end.isObject()) {
                if (end.has("exitCode")) {
                    exitCode = end.get("exitCode").asInt(0);
                } else if (end.has("exit_code")) {
                    exitCode = end.get("exit_code").asInt(0);
                }
                if (end.has("error") && !end.get("error").isNull() && !end.get("error").asString().isBlank()) {
                    stderr.append(end.get("error").asString());
                }
            }
        }
        return new BrowserProvider.ShellResult(exitCode, stdout.toString(), stderr.toString());
    }

    static byte[] encodeConnectEnvelope(byte flags, byte[] payload) {
        ByteBuffer buf = ByteBuffer.allocate(5 + payload.length);
        buf.put(flags);
        buf.putInt(payload.length);
        buf.put(payload);
        return buf.array();
    }

    private static String decodeBase64Utf8(String b64) {
        if (b64 == null || b64.isBlank()) {
            return "";
        }
        try {
            return new String(Base64.getDecoder().decode(b64), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException ex) {
            return b64;
        }
    }

    private HttpResponse<String> sendControlRaw(String method, String path, Object body, Duration timeout) {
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
        return send(req.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private JsonNode sendControlJson(String method, String path, Object body, Duration timeout) {
        HttpResponse<String> resp = sendControlRaw(method, path, body, timeout);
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
        String trafficToken = firstText(node, "trafficAccessToken", "trafficToken");
        String domain = firstText(node, "domain");
        if (domain.isBlank()) {
            domain = sandboxDomain;
        }
        return new SandboxHandle(id, tpl, envdToken, trafficToken, domain);
    }

    private static void applyEnvdAuth(HttpRequest.Builder req, String envdToken) {
        req.header("Authorization", ENVD_BASIC_AUTH);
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
