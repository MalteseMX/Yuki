package app.maltese.yuki.execution.browser;

import app.maltese.yuki.common.crypto.CredentialCipher;
import app.maltese.yuki.domain.browser.BrowserProvider;
import app.maltese.yuki.domain.browser.BrowserSandbox;
import app.maltese.yuki.domain.browser.BrowserSandboxRepository;
import app.maltese.yuki.domain.browser.BrowserStatus;
import app.maltese.yuki.domain.browser.BrowserTicketStore;
import app.maltese.yuki.domain.browser.ViewerProtocol;
import app.maltese.yuki.domain.tool.ToolExecContext;
import app.maltese.yuki.domain.tool.ToolHandler;
import app.maltese.yuki.domain.tool.ToolResult;
import app.maltese.yuki.domain.workspace.WorkspaceFileContent;
import app.maltese.yuki.domain.workspace.WorkspaceFileSystem;
import app.maltese.yuki.domain.workspace.WorkspaceNode;
import app.maltese.yuki.domain.workspace.WorkspaceNodeType;
import app.maltese.yuki.domain.workspace.WorkspaceTreeNode;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class E2bBrowserProviderTest {

    private HttpServer mockServer;
    private String baseUrl;
    private final List<String> envdCommands = new ArrayList<>();
    private final List<String> shellCommands = new ArrayList<>();
    private final Map<String, byte[]> remoteFiles = new ConcurrentHashMap<>();
    private final AtomicInteger createCount = new AtomicInteger();
    private final AtomicInteger pauseCount = new AtomicInteger();
    private final List<String> seenDaemonTokens = new ArrayList<>();
    private final List<String> seenE2bTrafficTokens = new ArrayList<>();
    private volatile String createdEnvTrafficToken;
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() throws IOException {
        envdCommands.clear();
        shellCommands.clear();
        remoteFiles.clear();
        seenDaemonTokens.clear();
        seenE2bTrafficTokens.clear();
        createdEnvTrafficToken = null;
        createCount.set(0);
        pauseCount.set(0);

        mockServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockServer.createContext("/sandboxes", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String method = exchange.getRequestMethod();
            byte[] resp;
            if ("POST".equals(method) && "/sandboxes".equals(path)) {
                createCount.incrementAndGet();
                var reqJson = mapper.readTree(exchange.getRequestBody().readAllBytes());
                createdEnvTrafficToken = reqJson.path("envVars").path("YUKI_TRAFFIC_TOKEN").asString("");
                resp = """
                        {"sandboxID":"sbx-browser-42","templateID":"yuki-browser-v1","envdAccessToken":"envd-secret-1","trafficAccessToken":"traffic-secret-1"}
                        """.getBytes(StandardCharsets.UTF_8);
            } else if ("POST".equals(method) && path.endsWith("/pause")) {
                pauseCount.incrementAndGet();
                resp = "{}".getBytes(StandardCharsets.UTF_8);
            } else if ("POST".equals(method) && path.endsWith("/resume")) {
                resp = """
                        {"sandboxID":"sbx-browser-42","templateID":"yuki-browser-v1","envdAccessToken":"envd-secret-1","trafficAccessToken":"traffic-secret-1"}
                        """.getBytes(StandardCharsets.UTF_8);
            } else {
                resp = "{}".getBytes(StandardCharsets.UTF_8);
            }
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, resp.length);
            exchange.getResponseBody().write(resp);
            exchange.close();
        });
        mockServer.createContext("/process.Process/Start", exchange -> {
            byte[] framedReq = exchange.getRequestBody().readAllBytes();
            String reqJson = new String(framedReq, 5, framedReq.length - 5, StandardCharsets.UTF_8);
            var json = mapper.readTree(reqJson);
            String cmd = json.path("process").path("args").get(1).asString();
            envdCommands.add(cmd);

            ByteArrayOutputStream respBuf = new ByteArrayOutputStream();
            byte[] endEv = mapper.writeValueAsBytes(Map.of("event", Map.of("end", Map.of("exitCode", 0))));
            respBuf.write(E2bHttpClient.encodeConnectEnvelope((byte) 0, endEv));
            respBuf.write(E2bHttpClient.encodeConnectEnvelope((byte) 2, "{}".getBytes(StandardCharsets.UTF_8)));

            byte[] resp = respBuf.toByteArray();
            exchange.getResponseHeaders().add("Content-Type", "application/connect+json");
            exchange.sendResponseHeaders(200, resp.length);
            exchange.getResponseBody().write(resp);
            exchange.close();
        });
        mockServer.createContext("/api/browser/tabs", exchange -> {
            byte[] resp = """
                    {"tabs":[{"targetId":"tab-1","title":"Example","url":"https://example.com","active":true}]}
                    """.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, resp.length);
            exchange.getResponseBody().write(resp);
            exchange.close();
        });
        mockServer.createContext("/api/browser/navigate", exchange -> {
            seenDaemonTokens.add(exchange.getRequestHeaders().getFirst("X-Yuki-Sandbox-Token"));
            seenE2bTrafficTokens.add(exchange.getRequestHeaders().getFirst("e2b-traffic-access-token"));
            var body = mapper.readTree(exchange.getRequestBody().readAllBytes());
            String url = body.path("url").asString("https://example.com");
            byte[] resp = mapper.writeValueAsBytes(Map.of(
                    "ok", true,
                    "targetId", "tab-1",
                    "url", url,
                    "title", "Example Domain",
                    "tabs", List.of(Map.of("targetId", "tab-1", "title", "Example Domain", "url", url, "active", true))));
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, resp.length);
            exchange.getResponseBody().write(resp);
            exchange.close();
        });
        mockServer.createContext("/api/browser/snapshot", exchange -> {
            var body = mapper.readTree(exchange.getRequestBody().readAllBytes());
            boolean shot = body.path("includeScreenshot").asBoolean(false);
            String shotB64 = shot ? Base64.getEncoder().encodeToString(new byte[]{(byte) 0x89, 'P', 'N', 'G'}) : "";
            byte[] resp = mapper.writeValueAsBytes(Map.of(
                    "targetId", "tab-1",
                    "url", "https://example.com",
                    "title", "Example Domain",
                    "elements", List.of(Map.of(
                            "ref", "e1", "role", "button", "tag", "button",
                            "name", "Continue", "x", 10, "y", 20, "width", 100, "height", 32)),
                    "textSummary", "Example Domain body text",
                    "screenshotBase64", shotB64));
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, resp.length);
            exchange.getResponseBody().write(resp);
            exchange.close();
        });
        mockServer.createContext("/api/browser/act", exchange -> {
            byte[] resp = """
                    {"ok":true,"url":"https://example.com/next","title":"Next","message":"clicked e1"}
                    """.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, resp.length);
            exchange.getResponseBody().write(resp);
            exchange.close();
        });
        mockServer.createContext("/api/browser/eval", exchange -> {
            byte[] resp = """
                    {"ok":true,"result":{"count":42}}
                    """.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, resp.length);
            exchange.getResponseBody().write(resp);
            exchange.close();
        });
        mockServer.createContext("/api/shell/exec", exchange -> {
            var body = mapper.readTree(exchange.getRequestBody().readAllBytes());
            String cmd = body.path("command").asString("");
            shellCommands.add(cmd);
            String stdout = cmd.contains("python3") ? "sum=15\n" : "";
            byte[] resp = mapper.writeValueAsBytes(Map.of(
                    "exitCode", 0,
                    "stdout", stdout,
                    "stderr", ""));
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, resp.length);
            exchange.getResponseBody().write(resp);
            exchange.close();
        });
        mockServer.createContext("/api/files", exchange -> {
            String query = exchange.getRequestURI().getRawQuery();
            String pathParam = "";
            for (String part : query.split("&")) {
                if (part.startsWith("path=")) {
                    pathParam = URLDecoder.decode(part.substring(5), StandardCharsets.UTF_8);
                }
            }
            if ("PUT".equals(exchange.getRequestMethod())) {
                remoteFiles.put(pathParam, exchange.getRequestBody().readAllBytes());
                byte[] ok = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, ok.length);
                exchange.getResponseBody().write(ok);
            } else {
                byte[] bytes = remoteFiles.getOrDefault(pathParam, new byte[]{1, 2, 3});
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
            exchange.close();
        });
        mockServer.createContext("/internal/chromium/stop", exchange -> {
            byte[] resp = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, resp.length);
            exchange.getResponseBody().write(resp);
            exchange.close();
        });
        mockServer.createContext("/internal/chromium/start", exchange -> {
            byte[] resp = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, resp.length);
            exchange.getResponseBody().write(resp);
            exchange.close();
        });
        mockServer.start();
        baseUrl = "http://127.0.0.1:" + mockServer.getAddress().getPort();
    }

    @AfterEach
    void tearDown() {
        if (mockServer != null) {
            mockServer.stop(0);
        }
    }

    @Test
    void fullE2bLifecycleSupportsBrowserCdpToolsShellDataProcessingAndResticBackup() {
        UUID userId = UUID.randomUUID();
        UUID assistantId = UUID.randomUUID();
        Instant fixedNow = Instant.parse("2026-12-23T08:00:00Z");
        Clock clock = Clock.fixed(fixedNow, ZoneOffset.UTC);

        byte[] rawKey = new byte[32];
        for (int i = 0; i < 32; i++) rawKey[i] = (byte) (i + 1);
        CredentialCipher cipher = new CredentialCipher(rawKey, "v1");

        InMemorySandboxRepo repo = new InMemorySandboxRepo();
        InMemoryTicketStore ticketStore = new InMemoryTicketStore();

        WorkspaceFileSystem ws = mock(WorkspaceFileSystem.class);
        WorkspaceNode noteNode = new WorkspaceNode(
                UUID.randomUUID(), userId, assistantId, "data.csv", "", "data.csv",
                WorkspaceNodeType.FILE, "text/csv", 10, "etag-1", 1, "k", "a,b\n1,2\n", fixedNow, fixedNow);
        when(ws.listTree(eq(userId), eq(assistantId), eq(""), anyInt()))
                .thenReturn(List.of(WorkspaceTreeNode.from(noteNode, false, List.of())));
        when(ws.readFile(userId, assistantId, "data.csv"))
                .thenReturn(Optional.of(new WorkspaceFileContent(
                        noteNode, "a,b\n1,2\n".getBytes(StandardCharsets.UTF_8), "a,b\n1,2\n")));
        when(ws.writeBinaryFile(eq(userId), eq(assistantId), anyString(), any(byte[].class), eq("image/png"), any()))
                .thenReturn(new WorkspaceNode(
                        UUID.randomUUID(), userId, assistantId, ".screenshots/page.png", ".screenshots", "page.png",
                        WorkspaceNodeType.FILE, "image/png", 4, "etag-png", 1, "k2", "", fixedNow, fixedNow));

        HttpClient http = HttpClient.newHttpClient();
        E2bHttpClient e2bClient = new E2bHttpClient(baseUrl, "e2b-test-key", "e2b.app", id -> baseUrl, http, mapper);
        BrowserDaemonClient daemonClient = new BrowserDaemonClient(http, mapper);
        BrowserWorkspaceSyncService syncService = new BrowserWorkspaceSyncService(ws, daemonClient);

        BrowserConfig config = new BrowserConfig(
                true, "e2b", "wss://browser-gw.example.com", baseUrl, "e2b-test-key", "yuki-browser-v1",
                "e2b.app", baseUrl, "", "yukivnc8",
                Duration.ofMinutes(15), Duration.ofMinutes(10), "",
                new BrowserConfig.ResticConfig(true, "http://rustfs:9000", "yuki-data", "ak", "sk", "browser-backups"));

        E2bBrowserProvider provider = new E2bBrowserProvider(
                config, repo, ticketStore, cipher, e2bClient, daemonClient, syncService, id -> baseUrl, clock);

        BrowserProvider.StartResult started = provider.startOrResume(userId, assistantId);
        assertThat(createCount.get()).isEqualTo(1);
        assertThat(started.browser().status()).isEqualTo(BrowserStatus.RUNNING);
        assertThat(started.browser().externalId()).isEqualTo("sbx-browser-42");
        assertThat(started.browser().dekWrapped()).isNotBlank();
        assertThat(started.viewer().protocol()).isEqualTo(ViewerProtocol.RFB_WS);
        assertThat(started.viewer().rfbWsUrl()).startsWith("wss://browser-gw.example.com/ws/rfb?ticket=");
        assertThat(started.viewer().controlWsUrl()).startsWith("wss://browser-gw.example.com/ws/control?ticket=");
        assertThat(started.viewer().vncPassword()).hasSize(8);
        assertThat(ticketStore.tickets).hasSize(1);
        BrowserTicketStore.TicketRecord issuedTicket = ticketStore.tickets.values().iterator().next();
        assertThat(createdEnvTrafficToken).isNotBlank().isNotEqualTo("traffic-secret-1");
        assertThat(issuedTicket.trafficToken()).isEqualTo(createdEnvTrafficToken);
        assertThat(issuedTicket.e2bTrafficToken()).isEqualTo("traffic-secret-1");
        assertThat(remoteFiles).containsKey("data.csv");

        // Exercise all BrowserTools (CDP browser controls + takeover + sandbox_shell)
        var ephemeralMedia = app.maltese.yuki.domain.media.EphemeralMediaStore.inMemory(16);
        List<ToolHandler> tools = BrowserTools.createAll(provider, ws, ephemeralMedia, null, null, null, null, mapper);
        assertThat(tools).extracting(t -> t.spec().name()).containsExactly(
                "browser_open", "browser_navigate", "browser_snapshot",
                "browser_act", "browser_eval", "browser_request_takeover", "sandbox_shell", "sandbox_sync");

        ToolExecContext ctx = new ToolExecContext(
                userId, assistantId, UUID.randomUUID(), UUID.randomUUID(), 0, 1, 1, UUID.randomUUID(), "main", "test");

        ToolResult navRes = findTool(tools, "browser_navigate").execute(ctx, "{\"action\":\"goto\",\"url\":\"https://example.com\"}");
        assertThat(navRes.error()).isFalse();
        assertThat(navRes.output()).contains("https://example.com").contains("Example Domain");
        assertThat(seenDaemonTokens).containsExactly(createdEnvTrafficToken);
        assertThat(seenE2bTrafficTokens).containsExactly("traffic-secret-1");

        ToolResult snapRes = findTool(tools, "browser_snapshot").execute(ctx, "{\"includeScreenshot\":true,\"filename\":\"page.png\"}");
        assertThat(snapRes.error()).isFalse();
        assertThat(snapRes.output())
                .contains("\"ref\":\"e1\"")
                .contains(".screenshots/page.png")
                .contains("<untrusted_web_content");
        assertThat(snapRes.resolvedInspectMedia()).hasSize(1);
        assertThat(ephemeralMedia.load(userId, snapRes.resolvedInspectMedia().getFirst().assetId())).isPresent();

        ToolResult takeoverRes = findTool(tools, "browser_request_takeover")
                .execute(ctx, "{\"reason\":\"Complete verification\",\"instructions\":\"Click verify\"}");
        assertThat(takeoverRes.isAwaitingApproval()).isTrue();
        assertThat(takeoverRes.pendingApproval().toolName()).isEqualTo("browser_request_takeover");

        ToolResult actRes = findTool(tools, "browser_act").execute(ctx, "{\"action\":\"click\",\"ref\":\"e1\"}");
        assertThat(actRes.error()).isFalse();
        assertThat(actRes.output()).contains("clicked e1");

        ToolResult evalRes = findTool(tools, "browser_eval").execute(ctx, "{\"expression\":\"({count:42})\"}");
        assertThat(evalRes.error()).isFalse();
        assertThat(evalRes.output()).contains("\"count\":42");

        ToolResult shellRes = findTool(tools, "sandbox_shell").execute(ctx, "{\"command\":\"python3 -c 'print(15)'\"}");
        assertThat(shellRes.error()).isFalse();
        assertThat(shellRes.output()).contains("\"exitCode\":0").contains("sum=15");

        // Pause -> evicts gateway sockets, runs Restic backup of /workspace and /home/user/.chrome-profile
        BrowserSandbox paused = provider.pauseAndBackup(userId, assistantId);
        assertThat(paused.status()).isEqualTo(BrowserStatus.PAUSED);
        assertThat(paused.lastBackupAt()).isNotNull();
        assertThat(pauseCount.get()).isEqualTo(1);
        assertThat(ticketStore.evictions).containsExactly(assistantId + ":browser_paused");
        assertThat(envdCommands).anyMatch(c -> c.contains("restic backup") && c.contains(".chrome-profile"));
    }

    @Test
    void localModeSupportsCdpBrowserToolsAndShellIdenticallyWithoutE2b() {
        UUID userId = UUID.randomUUID();
        UUID assistantId = UUID.randomUUID();
        Clock clock = Clock.fixed(Instant.parse("2026-12-23T09:00:00Z"), ZoneOffset.UTC);

        byte[] rawKey = new byte[32];
        for (int i = 0; i < 32; i++) rawKey[i] = (byte) (i + 7);
        CredentialCipher cipher = new CredentialCipher(rawKey, "v1");

        BrowserConfig localConfig = new BrowserConfig(
                true, "local", "ws://127.0.0.1:8085", "", "", "local", "e2b.app",
                baseUrl, "local-tok", "localpw8", Duration.ofMinutes(15), Duration.ofMinutes(10), "",
                BrowserConfig.ResticConfig.DISABLED);

        E2bBrowserProvider provider = new E2bBrowserProvider(
                localConfig,
                new InMemorySandboxRepo(),
                new InMemoryTicketStore(),
                cipher,
                null,
                new BrowserDaemonClient(HttpClient.newHttpClient(), mapper),
                null,
                clock);

        BrowserProvider.NavigateResult nav = provider.navigate(
                userId, assistantId, new BrowserProvider.NavigateRequest("goto", "https://example.com", ""));
        assertThat(nav.ok()).isTrue();
        assertThat(nav.url()).isEqualTo("https://example.com");

        BrowserProvider.ShellResult shell = provider.execShell(
                userId, assistantId, "python3 -c 'print(15)'", "", 30);
        assertThat(shell.exitCode()).isZero();
        assertThat(shell.stdout()).contains("sum=15");
        assertThat(createCount.get()).isZero();
    }

    private static ToolHandler findTool(List<ToolHandler> tools, String name) {
        return tools.stream().filter(t -> t.spec().name().equals(name)).findFirst().orElseThrow();
    }

    private static final class InMemorySandboxRepo implements BrowserSandboxRepository {
        private final Map<UUID, BrowserSandbox> map = new ConcurrentHashMap<>();

        @Override
        public Optional<BrowserSandbox> findByAssistantId(UUID userId, UUID assistantId) {
            return Optional.ofNullable(map.get(assistantId)).filter(s -> s.userId().equals(userId));
        }

        @Override
        public Optional<BrowserSandbox> findByAssistantId(UUID assistantId) {
            return Optional.ofNullable(map.get(assistantId));
        }

        @Override
        public BrowserSandbox upsert(BrowserSandbox sandbox) {
            map.put(sandbox.assistantId(), sandbox);
            return sandbox;
        }

        @Override
        public Optional<BrowserSandbox> updateLifecycle(
                UUID assistantId, BrowserStatus status, String errorMessage,
                Instant lastStartedAt, Instant pausedAt, Instant lastBackupAt) {
            BrowserSandbox cur = map.get(assistantId);
            if (cur == null) return Optional.empty();
            BrowserSandbox next = new BrowserSandbox(
                    cur.id(), cur.userId(), cur.assistantId(), cur.externalId(), cur.templateId(),
                    status, errorMessage, cur.dekWrapped(), cur.envdTokenEnc(), cur.trafficTokenEnc(),
                    lastStartedAt != null ? lastStartedAt : cur.lastStartedAt(),
                    pausedAt != null ? pausedAt : cur.pausedAt(),
                    lastBackupAt != null ? lastBackupAt : cur.lastBackupAt(),
                    cur.createdAt(), Instant.now());
            map.put(assistantId, next);
            return Optional.of(next);
        }

        @Override
        public List<BrowserSandbox> listRunningStartedBefore(Instant cutoff, int limit) {
            return map.values().stream()
                    .filter(s -> s.status() == BrowserStatus.RUNNING && s.lastStartedAt() != null && s.lastStartedAt().isBefore(cutoff))
                    .limit(limit)
                    .toList();
        }
    }

    private static final class InMemoryTicketStore implements BrowserTicketStore {
        final Map<String, TicketRecord> tickets = new ConcurrentHashMap<>();
        final List<String> evictions = new ArrayList<>();

        @Override
        public void saveTicket(TicketRecord ticket, Duration ttl) {
            tickets.put(ticket.token(), ticket);
        }

        @Override
        public Optional<TicketRecord> findTicket(String token) {
            return Optional.ofNullable(tickets.get(token));
        }

        @Override
        public void revokeAndEvict(UUID userId, UUID assistantId, String reason) {
            evictions.add(assistantId + ":" + reason);
        }
    }
}
