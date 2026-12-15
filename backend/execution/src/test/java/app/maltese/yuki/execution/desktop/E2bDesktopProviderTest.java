package app.maltese.yuki.execution.desktop;

import app.maltese.yuki.common.crypto.CredentialCipher;
import app.maltese.yuki.domain.desktop.DesktopProvider;
import app.maltese.yuki.domain.desktop.DesktopSandbox;
import app.maltese.yuki.domain.desktop.DesktopSandboxRepository;
import app.maltese.yuki.domain.desktop.DesktopStatus;
import app.maltese.yuki.domain.desktop.DesktopTicketStore;
import app.maltese.yuki.domain.desktop.ViewerProtocol;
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

import java.io.IOException;
import java.net.InetSocketAddress;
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
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class E2bDesktopProviderTest {

    private HttpServer mockServer;
    private String baseUrl;
    private final List<String> executedCommands = new ArrayList<>();
    private final Map<String, byte[]> remoteFiles = new ConcurrentHashMap<>();
    private final AtomicInteger createCount = new AtomicInteger();
    private final AtomicInteger pauseCount = new AtomicInteger();
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() throws IOException {
        executedCommands.clear();
        remoteFiles.clear();
        createCount.set(0);
        pauseCount.set(0);

        mockServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockServer.createContext("/sandboxes", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String method = exchange.getRequestMethod();
            byte[] resp;
            if ("POST".equals(method) && "/sandboxes".equals(path)) {
                createCount.incrementAndGet();
                resp = """
                        {"sandboxID":"sbx-test-42","templateID":"yuki-desktop-v1","envdAccessToken":"envd-secret-1","trafficAccessToken":"traffic-secret-1"}
                        """.getBytes(StandardCharsets.UTF_8);
            } else if ("POST".equals(method) && path.endsWith("/pause")) {
                pauseCount.incrementAndGet();
                resp = "{}".getBytes(StandardCharsets.UTF_8);
            } else if ("POST".equals(method) && path.endsWith("/resume")) {
                resp = """
                        {"sandboxID":"sbx-test-42","templateID":"yuki-desktop-v1","envdAccessToken":"envd-secret-1","trafficAccessToken":"traffic-secret-1"}
                        """.getBytes(StandardCharsets.UTF_8);
            } else if ("POST".equals(method) && path.endsWith("/timeout")) {
                resp = "{}".getBytes(StandardCharsets.UTF_8);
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
            executedCommands.add(cmd);
            String stdout = cmd.contains("echo hello") ? "hello\n" : "";

            java.io.ByteArrayOutputStream respBuf = new java.io.ByteArrayOutputStream();
            if (!stdout.isEmpty()) {
                String b64 = Base64.getEncoder().encodeToString(stdout.getBytes(StandardCharsets.UTF_8));
                byte[] dataEv = mapper.writeValueAsBytes(Map.of("event", Map.of("data", Map.of("stdout", b64))));
                respBuf.write(E2bHttpClient.encodeConnectEnvelope((byte) 0, dataEv));
            }
            byte[] endEv = mapper.writeValueAsBytes(Map.of("event", Map.of("end", Map.of("exitCode", 0))));
            respBuf.write(E2bHttpClient.encodeConnectEnvelope((byte) 0, endEv));
            respBuf.write(E2bHttpClient.encodeConnectEnvelope((byte) 2, "{}".getBytes(StandardCharsets.UTF_8)));

            byte[] resp = respBuf.toByteArray();
            exchange.getResponseHeaders().add("Content-Type", "application/connect+json");
            exchange.sendResponseHeaders(200, resp.length);
            exchange.getResponseBody().write(resp);
            exchange.close();
        });
        mockServer.createContext("/files", exchange -> {
            String query = exchange.getRequestURI().getRawQuery();
            String pathParam = "";
            for (String part : query.split("&")) {
                if (part.startsWith("path=")) {
                    pathParam = java.net.URLDecoder.decode(part.substring(5), StandardCharsets.UTF_8);
                }
            }
            if ("POST".equals(exchange.getRequestMethod())) {
                remoteFiles.put(pathParam, exchange.getRequestBody().readAllBytes());
                exchange.sendResponseHeaders(200, 0);
            } else {
                byte[] bytes = remoteFiles.getOrDefault(pathParam, new byte[]{1, 2, 3});
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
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
    void fullLifecycleWrapsDekSyncsWorkspaceIssuesRedisTicketBacksUpWithResticAndEvicts() {
        UUID userId = UUID.randomUUID();
        UUID assistantId = UUID.randomUUID();
        Instant fixedNow = Instant.parse("2026-12-17T08:00:00Z");
        Clock clock = Clock.fixed(fixedNow, ZoneOffset.UTC);

        byte[] rawKey = new byte[32];
        for (int i = 0; i < 32; i++) rawKey[i] = (byte) (i + 1);
        CredentialCipher cipher = new CredentialCipher(rawKey, "v1");

        InMemorySandboxRepo repo = new InMemorySandboxRepo();
        InMemoryTicketStore ticketStore = new InMemoryTicketStore();

        WorkspaceFileSystem ws = mock(WorkspaceFileSystem.class);
        WorkspaceNode noteNode = new WorkspaceNode(
                UUID.randomUUID(), userId, assistantId, "notes.md", "", "notes.md",
                WorkspaceNodeType.FILE, "text/markdown", 11, "etag-1", 1, "k", "hello world", fixedNow, fixedNow);
        when(ws.listTree(eq(userId), eq(assistantId), eq(""), anyInt()))
                .thenReturn(List.of(WorkspaceTreeNode.from(noteNode, false, List.of())));
        when(ws.readFile(userId, assistantId, "notes.md"))
                .thenReturn(Optional.of(new WorkspaceFileContent(
                        noteNode, "hello world".getBytes(StandardCharsets.UTF_8), "hello world")));

        E2bHttpClient e2bClient = new E2bHttpClient(
                baseUrl, "e2b-test-key", "e2b.app", id -> baseUrl, HttpClient.newHttpClient(), mapper);
        DesktopWorkspaceSyncService syncService = new DesktopWorkspaceSyncService(ws, e2bClient);

        DesktopConfig config = new DesktopConfig(
                true, "e2b", "wss://desktop-gw.example.com", baseUrl, "e2b-test-key", "yuki-desktop-v1",
                "e2b.app", "http://127.0.0.1:6080", "", "yukivnc8",
                Duration.ofMinutes(15), Duration.ofMinutes(10), "",
                new DesktopConfig.ResticConfig(true, "http://rustfs:9000", "yuki-data", "ak", "sk", "desktop-backups"));

        E2bDesktopProvider provider = new E2bDesktopProvider(
                config, repo, ticketStore, cipher, e2bClient, syncService, clock);

        DesktopProvider.StartResult started = provider.startOrResume(userId, assistantId);
        assertThat(createCount.get()).isEqualTo(1);
        assertThat(started.desktop().status()).isEqualTo(DesktopStatus.RUNNING);
        assertThat(started.desktop().externalId()).isEqualTo("sbx-test-42");
        assertThat(started.desktop().dekWrapped()).isNotBlank();
        assertThat(started.viewer().protocol()).isEqualTo(ViewerProtocol.RFB_WS);
        assertThat(started.viewer().rfbWsUrl()).startsWith("wss://desktop-gw.example.com/ws/rfb?ticket=");
        assertThat(started.viewer().controlWsUrl()).startsWith("wss://desktop-gw.example.com/ws/control?ticket=");
        assertThat(started.viewer().vncPassword()).hasSize(8);
        assertThat(ticketStore.tickets).hasSize(1);
        assertThat(ticketStore.tickets.values().iterator().next().trafficToken()).isEqualTo("traffic-secret-1");
        assertThat(remoteFiles).containsKey("/workspace/notes.md");

        // Tool execution via DesktopTools
        List<ToolHandler> tools = DesktopTools.createAll(provider, ws, mapper);
        ToolHandler execTool = tools.stream().filter(t -> t.spec().name().equals("desktop_exec")).findFirst().orElseThrow();
        ToolExecContext ctx = new ToolExecContext(
                userId, assistantId, UUID.randomUUID(), UUID.randomUUID(), 0, 1, 1, UUID.randomUUID(), "main", "test");
        ToolResult execRes = execTool.execute(ctx, "{\"command\":\"echo hello\"}");
        assertThat(execRes.error()).isFalse();
        assertThat(execRes.output()).contains("\"exitCode\":0").contains("hello");

        // Pause -> evicts gateway sockets, runs Restic backup with DEK, pauses sandbox
        DesktopSandbox paused = provider.pauseAndBackup(userId, assistantId);
        assertThat(paused.status()).isEqualTo(DesktopStatus.PAUSED);
        assertThat(paused.lastBackupAt()).isNotNull();
        assertThat(pauseCount.get()).isEqualTo(1);
        assertThat(ticketStore.evictions).containsExactly(assistantId + ":desktop_paused");
        assertThat(executedCommands).anyMatch(c -> c.contains("restic backup"));
    }

    private static final class InMemorySandboxRepo implements DesktopSandboxRepository {
        private final Map<UUID, DesktopSandbox> map = new ConcurrentHashMap<>();

        @Override
        public Optional<DesktopSandbox> findByAssistantId(UUID userId, UUID assistantId) {
            return Optional.ofNullable(map.get(assistantId)).filter(s -> s.userId().equals(userId));
        }

        @Override
        public Optional<DesktopSandbox> findByAssistantId(UUID assistantId) {
            return Optional.ofNullable(map.get(assistantId));
        }

        @Override
        public DesktopSandbox upsert(DesktopSandbox sandbox) {
            map.put(sandbox.assistantId(), sandbox);
            return sandbox;
        }

        @Override
        public Optional<DesktopSandbox> updateLifecycle(
                UUID assistantId, DesktopStatus status, String errorMessage,
                Instant lastStartedAt, Instant pausedAt, Instant lastBackupAt) {
            DesktopSandbox cur = map.get(assistantId);
            if (cur == null) return Optional.empty();
            DesktopSandbox next = new DesktopSandbox(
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
        public List<DesktopSandbox> listRunningStartedBefore(Instant cutoff, int limit) {
            return map.values().stream()
                    .filter(s -> s.status() == DesktopStatus.RUNNING && s.lastStartedAt() != null && s.lastStartedAt().isBefore(cutoff))
                    .limit(limit)
                    .toList();
        }
    }

    private static final class InMemoryTicketStore implements DesktopTicketStore {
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
