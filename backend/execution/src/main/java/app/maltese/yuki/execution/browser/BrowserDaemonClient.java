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
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Pure JDK {@link HttpClient} adapter speaking directly to the in-sandbox Go {@code yuki-daemon}
 * on {@code :6080} for CDP browser control, workspace shell execution, and workspace file sync.
 *
 * <p>Works identically in both E2B ({@code https://6080-{sandboxId}.{domain}}) and local/Docker
 * ({@code http://127.0.0.1:6080}) modes.
 */
public final class BrowserDaemonClient {

    private final HttpClient httpClient;
    private final ObjectMapper mapper;

    public BrowserDaemonClient(HttpClient httpClient, ObjectMapper mapper) {
        this.httpClient = httpClient == null
                ? HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build()
                : httpClient;
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
    }

    public List<BrowserProvider.BrowserTab> listTabs(String daemonBaseUrl, String trafficToken) {
        return listTabs(daemonBaseUrl, SandboxAuthTokens.daemonOnly(trafficToken));
    }

    public List<BrowserProvider.BrowserTab> listTabs(String daemonBaseUrl, SandboxAuthTokens authTokens) {
        JsonNode resp = sendJson(daemonBaseUrl, authTokens, "GET", "/api/browser/tabs", null, Duration.ofSeconds(20));
        return parseTabs(resp.path("tabs"));
    }

    public BrowserProvider.NavigateResult navigate(
            String daemonBaseUrl,
            String trafficToken,
            BrowserProvider.NavigateRequest request) {
        return navigate(daemonBaseUrl, SandboxAuthTokens.daemonOnly(trafficToken), request);
    }

    public BrowserProvider.NavigateResult navigate(
            String daemonBaseUrl,
            SandboxAuthTokens authTokens,
            BrowserProvider.NavigateRequest request) {
        DomainPreconditions.requireNonNull(request, "request");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("action", request.action());
        if (!request.url().isBlank()) {
            body.put("url", request.url());
        }
        if (!request.targetId().isBlank()) {
            body.put("targetId", request.targetId());
        }
        JsonNode resp = sendJson(daemonBaseUrl, authTokens, "POST", "/api/browser/navigate", body, Duration.ofSeconds(45));
        return new BrowserProvider.NavigateResult(
                resp.path("ok").asBoolean(true),
                resp.path("targetId").asString(""),
                resp.path("url").asString(""),
                resp.path("title").asString(""),
                parseTabs(resp.path("tabs")));
    }

    public BrowserProvider.SnapshotResult snapshot(
            String daemonBaseUrl,
            String trafficToken,
            BrowserProvider.SnapshotOptions options) {
        return snapshot(daemonBaseUrl, SandboxAuthTokens.daemonOnly(trafficToken), options);
    }

    public BrowserProvider.SnapshotResult snapshot(
            String daemonBaseUrl,
            SandboxAuthTokens authTokens,
            BrowserProvider.SnapshotOptions options) {
        BrowserProvider.SnapshotOptions opt = options == null ? BrowserProvider.SnapshotOptions.defaults() : options;
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("includeScreenshot", opt.includeScreenshot());
        body.put("maxElements", opt.maxElements());
        body.put("maxTextChars", opt.maxTextChars());
        JsonNode resp = sendJson(daemonBaseUrl, authTokens, "POST", "/api/browser/snapshot", body, Duration.ofSeconds(45));
        List<BrowserProvider.BrowserElement> elements = new ArrayList<>();
        JsonNode elemArr = resp.path("elements");
        if (elemArr.isArray()) {
            for (JsonNode el : elemArr) {
                elements.add(new BrowserProvider.BrowserElement(
                        el.path("ref").asString(""),
                        el.path("role").asString(""),
                        el.path("tag").asString(""),
                        el.path("name").asString(""),
                        el.path("value").asString(""),
                        el.path("href").asString(""),
                        el.path("disabled").asBoolean(false),
                        el.path("x").asDouble(0.0),
                        el.path("y").asDouble(0.0),
                        el.path("width").asDouble(0.0),
                        el.path("height").asDouble(0.0)));
            }
        }
        return new BrowserProvider.SnapshotResult(
                resp.path("targetId").asString(""),
                resp.path("url").asString(""),
                resp.path("title").asString(""),
                elements,
                resp.path("textSummary").asString(""),
                resp.path("screenshotBase64").asString(""));
    }

    public BrowserProvider.ActResult act(
            String daemonBaseUrl,
            String trafficToken,
            BrowserProvider.ActRequest request) {
        return act(daemonBaseUrl, SandboxAuthTokens.daemonOnly(trafficToken), request);
    }

    public BrowserProvider.ActResult act(
            String daemonBaseUrl,
            SandboxAuthTokens authTokens,
            BrowserProvider.ActRequest request) {
        DomainPreconditions.requireNonNull(request, "request");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("action", request.action());
        if (!request.ref().isBlank()) {
            body.put("ref", request.ref());
        }
        if (!request.selector().isBlank()) {
            body.put("selector", request.selector());
        }
        if (!request.text().isEmpty()) {
            body.put("text", request.text());
        }
        if (!request.key().isBlank()) {
            body.put("key", request.key());
        }
        if (!request.value().isEmpty()) {
            body.put("value", request.value());
        }
        if (request.deltaY() != 0) {
            body.put("deltaY", request.deltaY());
        }
        if (request.waitMs() > 0) {
            body.put("waitMs", request.waitMs());
        }
        JsonNode resp = sendJson(daemonBaseUrl, authTokens, "POST", "/api/browser/act", body, Duration.ofSeconds(45));
        return new BrowserProvider.ActResult(
                resp.path("ok").asBoolean(true),
                resp.path("url").asString(""),
                resp.path("title").asString(""),
                resp.path("message").asString(""));
    }

    public BrowserProvider.EvalResult evalJs(String daemonBaseUrl, String trafficToken, String expression) {
        return evalJs(daemonBaseUrl, SandboxAuthTokens.daemonOnly(trafficToken), expression);
    }

    public BrowserProvider.EvalResult evalJs(String daemonBaseUrl, SandboxAuthTokens authTokens, String expression) {
        DomainPreconditions.requireNonBlank(expression, "expression");
        JsonNode resp = sendJson(
                daemonBaseUrl,
                authTokens,
                "POST",
                "/api/browser/eval",
                Map.of("expression", expression),
                Duration.ofSeconds(30));
        JsonNode resultNode = resp.get("result");
        String resultJson = (resultNode == null || resultNode.isMissingNode() || resultNode.isNull())
                ? ""
                : resultNode.toString();
        return new BrowserProvider.EvalResult(
                resp.path("ok").asBoolean(true),
                resultJson,
                resp.path("error").asString(""));
    }

    public BrowserProvider.ShellResult execShell(
            String daemonBaseUrl,
            String trafficToken,
            String command,
            String workdir,
            int timeoutSeconds) {
        return execShell(daemonBaseUrl, SandboxAuthTokens.daemonOnly(trafficToken), command, workdir, timeoutSeconds);
    }

    public BrowserProvider.ShellResult execShell(
            String daemonBaseUrl,
            SandboxAuthTokens authTokens,
            String command,
            String workdir,
            int timeoutSeconds) {
        DomainPreconditions.requireNonBlank(command, "command");
        int bounded = Math.max(5, Math.min(300, timeoutSeconds <= 0 ? 60 : timeoutSeconds));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("command", command);
        if (workdir != null && !workdir.isBlank()) {
            body.put("workdir", workdir.trim());
        }
        body.put("timeoutSeconds", bounded);
        JsonNode resp = sendJson(
                daemonBaseUrl,
                authTokens,
                "POST",
                "/api/shell/exec",
                body,
                Duration.ofSeconds(bounded + 15L));
        return new BrowserProvider.ShellResult(
                resp.path("exitCode").asInt(0),
                resp.path("stdout").asString(""),
                resp.path("stderr").asString(""));
    }

    public void writeFile(String daemonBaseUrl, String trafficToken, String relPath, byte[] bytes) {
        writeFile(daemonBaseUrl, SandboxAuthTokens.daemonOnly(trafficToken), relPath, bytes);
    }

    public void writeFile(String daemonBaseUrl, SandboxAuthTokens authTokens, String relPath, byte[] bytes) {
        String encoded = URLEncoder.encode(relPath, StandardCharsets.UTF_8);
        HttpRequest.Builder req = HttpRequest.newBuilder()
                .uri(URI.create(stripTrailingSlash(daemonBaseUrl) + "/api/files?path=" + encoded))
                .timeout(Duration.ofSeconds(30))
                .header("Content-Type", "application/octet-stream")
                .PUT(HttpRequest.BodyPublishers.ofByteArray(bytes == null ? new byte[0] : bytes));
        applyAuth(req, authTokens);
        HttpResponse<String> resp = send(req.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
            throw new IllegalStateException("Sandbox daemon writeFile failed HTTP "
                    + resp.statusCode() + ": " + resp.body());
        }
    }

    public byte[] readFile(String daemonBaseUrl, String trafficToken, String relPath) {
        return readFile(daemonBaseUrl, SandboxAuthTokens.daemonOnly(trafficToken), relPath);
    }

    public byte[] readFile(String daemonBaseUrl, SandboxAuthTokens authTokens, String relPath) {
        String encoded = URLEncoder.encode(relPath, StandardCharsets.UTF_8);
        HttpRequest.Builder req = HttpRequest.newBuilder()
                .uri(URI.create(stripTrailingSlash(daemonBaseUrl) + "/api/files?path=" + encoded))
                .timeout(Duration.ofSeconds(30))
                .GET();
        applyAuth(req, authTokens);
        HttpResponse<byte[]> resp = send(req.build(), HttpResponse.BodyHandlers.ofByteArray());
        if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
            throw new IllegalStateException("Sandbox daemon readFile failed HTTP " + resp.statusCode());
        }
        return resp.body();
    }

    private JsonNode sendJson(
            String daemonBaseUrl,
            SandboxAuthTokens authTokens,
            String method,
            String path,
            Object body,
            Duration timeout) {
        String base = stripTrailingSlash(DomainPreconditions.requireNonBlank(daemonBaseUrl, "daemonBaseUrl"));
        HttpRequest.Builder req = HttpRequest.newBuilder()
                .uri(URI.create(base + path))
                .timeout(timeout)
                .header("Accept", "application/json");
        applyAuth(req, authTokens);
        if (body != null) {
            req.header("Content-Type", "application/json");
            req.method(method, HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body), StandardCharsets.UTF_8));
        } else {
            req.method(method, HttpRequest.BodyPublishers.noBody());
        }
        HttpResponse<String> resp = send(req.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
            throw new IllegalStateException("Sandbox daemon " + method + " " + path + " failed HTTP "
                    + resp.statusCode() + ": " + resp.body());
        }
        if (resp.body() == null || resp.body().isBlank()) {
            return mapper.createObjectNode();
        }
        return mapper.readTree(resp.body());
    }

    private List<BrowserProvider.BrowserTab> parseTabs(JsonNode arr) {
        List<BrowserProvider.BrowserTab> tabs = new ArrayList<>();
        if (arr != null && arr.isArray()) {
            for (JsonNode t : arr) {
                tabs.add(new BrowserProvider.BrowserTab(
                        t.path("targetId").asString(""),
                        t.path("title").asString(""),
                        t.path("url").asString(""),
                        t.path("active").asBoolean(false)));
            }
        }
        return tabs;
    }

    private static void applyAuth(HttpRequest.Builder req, SandboxAuthTokens authTokens) {
        if (authTokens == null) {
            return;
        }
        if (!authTokens.daemonToken().isBlank()) {
            req.header("X-Yuki-Sandbox-Token", authTokens.daemonToken());
        }
        if (!authTokens.e2bTrafficToken().isBlank()) {
            req.header("e2b-traffic-access-token", authTokens.e2bTrafficToken());
        }
    }

    private <T> HttpResponse<T> send(HttpRequest req, HttpResponse.BodyHandler<T> handler) {
        try {
            return httpClient.send(req, handler);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Sandbox daemon HTTP call interrupted", ex);
        } catch (IOException ex) {
            throw new IllegalStateException("Sandbox daemon HTTP call failed: " + ex.getMessage(), ex);
        }
    }

    private static String stripTrailingSlash(String url) {
        String s = url.trim();
        while (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }
}
