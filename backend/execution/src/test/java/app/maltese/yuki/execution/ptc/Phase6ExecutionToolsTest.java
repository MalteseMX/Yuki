package app.maltese.yuki.execution.ptc;

import app.maltese.yuki.common.crypto.CredentialCipher;
import app.maltese.yuki.common.crypto.EncryptedSecret;
import app.maltese.yuki.domain.mcp.McpServer;
import app.maltese.yuki.domain.mcp.McpServerRepository;
import app.maltese.yuki.domain.shared.JsonObject;
import app.maltese.yuki.domain.tool.NewToolApproval;
import app.maltese.yuki.domain.tool.NewToolCall;
import app.maltese.yuki.domain.tool.ProgramAccess;
import app.maltese.yuki.domain.tool.ReviewDecisionType;
import app.maltese.yuki.domain.tool.RiskLevel;
import app.maltese.yuki.domain.tool.ToolApproval;
import app.maltese.yuki.domain.tool.ToolApprovalRepository;
import app.maltese.yuki.domain.tool.ToolApprovalStatus;
import app.maltese.yuki.domain.tool.ToolAvcEvaluator;
import app.maltese.yuki.domain.tool.ToolCallRecord;
import app.maltese.yuki.domain.tool.ToolCallRepository;
import app.maltese.yuki.domain.tool.ToolCallStatus;
import app.maltese.yuki.domain.tool.ToolDispatcher;
import app.maltese.yuki.domain.tool.ToolExecContext;
import app.maltese.yuki.domain.tool.ToolHandler;
import app.maltese.yuki.domain.tool.ToolResult;
import app.maltese.yuki.domain.tool.ToolReviewer;
import app.maltese.yuki.domain.tool.ToolRisk;
import app.maltese.yuki.domain.tool.ToolSpec;
import app.maltese.yuki.execution.mcp.HttpMcpClient;
import app.maltese.yuki.execution.search.TavilySearchTool;
import app.maltese.yuki.execution.subagent.SpawnSubagentTool;
import app.maltese.yuki.execution.tool.DefaultToolDispatcher;
import app.maltese.yuki.execution.tool.DefaultToolRegistry;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class Phase6ExecutionToolsTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void javaGrpcClientExecutesRealRustJsRuntimeSidecarWithJournalReplayAndOutcomeUnknown() throws Exception {
        Path unixBinary = Path.of("../../sandbox/js_runtime/target/debug/js_runtime").toAbsolutePath().normalize();
        Path winBinary = Path.of("../../sandbox/js_runtime/target/debug/js_runtime.exe").toAbsolutePath().normalize();
        Path binary = Files.isExecutable(winBinary) ? winBinary : unixBinary;
        assertThat(Files.isExecutable(binary))
                .as("Expected compiled Rust js_runtime binary at " + unixBinary + " or " + winBinary)
                .isTrue();

        Process proc = new ProcessBuilder(binary.toString(), "--addr", "127.0.0.1:0")
                .redirectErrorStream(false)
                .start();
        try {
            String listenLine;
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
                listenLine = reader.readLine();
            }
            assertThat(listenLine).isNotNull().startsWith("LISTENING ");
            String addr = listenLine.substring("LISTENING ".length()).trim();

            InMemoryToolCallRepo callRepo = new InMemoryToolCallRepo();
            ProgramJournal journal = new ProgramJournal(null, callRepo);
            DefaultToolRegistry registry = new DefaultToolRegistry();

            AtomicInteger priceCalls = new AtomicInteger();
            CountDownLatch parallelLatch = new CountDownLatch(2);
            registry.register(new ToolHandler() {
                @Override
                public ToolSpec spec() {
                    return new ToolSpec("get_price", "Get price",
                            new JsonObject("{\"type\":\"object\",\"properties\":{\"symbol\":{\"type\":\"string\"}}}"),
                            ToolRisk.SAFE, ProgramAccess.READ);
                }

                @Override
                public ToolResult execute(ToolExecContext context, String argumentsJson) {
                    priceCalls.incrementAndGet();
                    parallelLatch.countDown();
                    try {
                        // Proves Promise.all runs both callbacks concurrently across Deno/V8 + Java virtual threads.
                        assertThat(parallelLatch.await(3, TimeUnit.SECONDS)).isTrue();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return ToolResult.failed("interrupted");
                    }
                    return argumentsJson.contains("BTC")
                            ? ToolResult.ok("{\"price\":100}")
                            : ToolResult.ok("{\"price\":50}");
                }
            });

            AtomicReference<ToolDispatcher> dispatcherRef = new AtomicReference<>();
            try (GrpcJsRuntimeClient grpcClient = new GrpcJsRuntimeClient(addr)) {
                RunCodeTool runCode = new RunCodeTool(grpcClient, journal, registry, dispatcherRef::get, MAPPER);
                registry.register(runCode);
                DefaultToolDispatcher dispatcher = new DefaultToolDispatcher(
                        registry, callRepo, null, (ctx, t, a) -> ToolReviewer.ReviewDecision.allowed("ok"), MAPPER);
                dispatcherRef.set(dispatcher);

                UUID userId = UUID.randomUUID();
                UUID assistantId = UUID.randomUUID();
                UUID runId = UUID.randomUUID();
                UUID parentCallId = UUID.randomUUID();
                ToolExecContext ctx = new ToolExecContext(
                        userId, assistantId, runId, runId, 0, 1, 1, parentCallId, "main", "sum prices");

                String scriptArgs = MAPPER.writeValueAsString(Map.of(
                        "code", """
                                console.log("running deno v8 from java");
                                const [a, b] = await Promise.all([
                                  tools.get_price({ symbol: "BTC" }),
                                  tools.get_price({ symbol: "ETH" }),
                                ]);
                                return { sum: a.price + b.price };
                                """));

                ToolResult first = dispatcher.execute(ctx, RunCodeTool.TOOL_NAME, scriptArgs, 0);
                assertThat(first.error()).isFalse();
                assertThat(first.output()).contains("\\\"sum\\\":150");
                assertThat(priceCalls.get()).isEqualTo(2);

                // Re-running with the same parentCallId replays from ProgramJournal without re-invoking get_price!
                ToolResult replayed = runCode.execute(ctx, scriptArgs);
                assertThat(replayed.error()).isFalse();
                assertThat(replayed.output()).contains("\\\"sum\\\":150");
                assertThat(priceCalls.get()).isEqualTo(2);

                // Simulate mid-flight crash on call #1 of a new parent -> marked outcome_unknown and refused!
                UUID crashedParent = UUID.randomUUID();
                ToolExecContext crashedCtx = new ToolExecContext(
                        userId, assistantId, runId, runId, 0, 1, 2, crashedParent, "main", "crash test");
                ProgramJournal.Reservation r1 = journal.reserveToolCall(crashedCtx, 1, "get_price", "{}");
                assertThat(r1.status()).isEqualTo(ProgramJournal.ReservationStatus.EXECUTE_NOW);
                // Do NOT complete -> simulate worker crash -> retry sees RUNNING and transitions to OUTCOME_UNKNOWN
                ProgramJournal.Reservation r2 = journal.reserveToolCall(crashedCtx, 1, "get_price", "{}");
                assertThat(r2.status()).isEqualTo(ProgramJournal.ReservationStatus.OUTCOME_UNKNOWN);
                assertThat(callRepo.findById(r1.childToolCallId()).orElseThrow().status())
                        .isEqualTo(ToolCallStatus.OUTCOME_UNKNOWN);
            }
        } finally {
            proc.destroyForcibly();
            proc.waitFor(3, TimeUnit.SECONDS);
        }
    }

    @Test
    void threeTierApprovalEscalatesAndVerifiesFrozenSha256OnResumption() {
        DefaultToolRegistry registry = new DefaultToolRegistry();
        AtomicInteger execCount = new AtomicInteger();
        registry.register(new ToolHandler() {
            @Override
            public ToolSpec spec() {
                return new ToolSpec("close_account", "Close account",
                        new JsonObject("{\"type\":\"object\",\"properties\":{\"confirm\":{\"type\":\"boolean\"}}}"),
                        ToolRisk.REVIEW_REQUIRED, ProgramAccess.NONE);
            }

            @Override
            public ToolResult execute(ToolExecContext context, String argumentsJson) {
                execCount.incrementAndGet();
                return ToolResult.ok("closed");
            }
        });

        Map<UUID, ToolApproval> approvals = new ConcurrentHashMap<>();
        ToolApprovalRepository approvalRepo = mock(ToolApprovalRepository.class);
        when(approvalRepo.create(any(NewToolApproval.class))).thenAnswer(inv -> {
            NewToolApproval n = inv.getArgument(0);
            ToolApproval a = new ToolApproval(
                    n.id(), n.userId(), n.assistantId(), n.runId(), n.toolCallId(), n.toolName(),
                    n.argumentsJson(), n.argumentsSha256(), n.riskLevel(), n.userSummary(), n.reason(),
                    ToolApprovalStatus.PENDING, "", null, n.expiresAt(), Instant.now());
            approvals.put(a.id(), a);
            return a;
        });
        when(approvalRepo.findById(any(), any())).thenAnswer(inv ->
                Optional.ofNullable(approvals.get(inv.getArgument(1))));

        ToolReviewer escalatingReviewer = (ctx, name, args) -> ToolReviewer.ReviewDecision.escalate(
                "Irreversible account deletion", RiskLevel.CRITICAL, "Confirm closing your account?");

        DefaultToolDispatcher dispatcher = new DefaultToolDispatcher(
                registry, null,
                (u, t, a, c) -> new ToolAvcEvaluator.Decision(ToolAvcEvaluator.Action.REQUIRE_REVIEW, "r", "", 1L),
                escalatingReviewer, approvalRepo, null, null, null, null, MAPPER);

        UUID userId = UUID.randomUUID();
        UUID assistantId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        ToolExecContext ctx = new ToolExecContext(
                userId, assistantId, runId, runId, 0, 1, 1, UUID.randomUUID(), "main", "close my account");

        ToolResult escalated = dispatcher.execute(ctx, "close_account", "{\"confirm\":true}", 0);
        assertThat(escalated.isAwaitingApproval()).isTrue();
        assertThat(execCount.get()).isZero();

        UUID approvalId = escalated.pendingApproval().approvalId();
        ToolApproval pending = approvals.get(approvalId);
        // Approve it
        approvals.put(approvalId, new ToolApproval(
                pending.id(), pending.userId(), pending.assistantId(), pending.runId(), pending.toolCallId(),
                pending.toolName(), pending.argumentsJson(), pending.argumentsSha256(), pending.riskLevel(),
                pending.userSummary(), pending.reason(), ToolApprovalStatus.APPROVED, "ok",
                Instant.now(), pending.expiresAt(), pending.createdAt()));

        // Tampered arguments -> blocked!
        ToolResult tampered = dispatcher.execute(
                ctx.withApprovedApprovalId(approvalId), "close_account", "{\"confirm\":false}", 0);
        assertThat(tampered.error()).isTrue();
        assertThat(tampered.output()).contains("arguments_sha256");
        assertThat(execCount.get()).isZero();

        // Exact matching arguments -> executed!
        ToolResult resumed = dispatcher.execute(
                ctx.withApprovedApprovalId(approvalId), "close_account", "{\"confirm\":true}", 0);
        assertThat(resumed.error()).isFalse();
        assertThat(resumed.output()).isEqualTo("closed");
        assertThat(execCount.get()).isEqualTo(1);
    }

    @Test
    void spawnSubagentEnforcesDepthAndForbiddenToolsAndHttpMcpAndTavilyWork() throws Exception {
        SpawnSubagentTool spawn = new SpawnSubagentTool(MAPPER);
        UUID uid = UUID.randomUUID();
        UUID aid = UUID.randomUUID();
        UUID rid = UUID.randomUUID();
        ToolExecContext mainCtx = new ToolExecContext(uid, aid, rid, rid, 0, 1, 1, UUID.randomUUID(), "main", "research");
        ToolExecContext subCtx = new ToolExecContext(uid, aid, rid, UUID.randomUUID(), 1, 1, 1, UUID.randomUUID(), "subagent", "sub");

        assertThat(spawn.execute(subCtx, "{\"tasks\":[{\"goal\":\"nested\"}]}").error()).isTrue();
        assertThat(spawn.execute(mainCtx,
                "{\"tasks\":[{\"goal\":\"bad\",\"allowedTools\":[\"send_message\"]}]}").error()).isTrue();

        ToolResult okSpawn = spawn.execute(mainCtx,
                "{\"mode\":\"parallel\",\"tasks\":[{\"goal\":\"Topic A\",\"allowedTools\":[\"web_search\"]},{\"goal\":\"Topic B\"}]}");
        assertThat(okSpawn.isSpawningSubAgents()).isTrue();
        assertThat(okSpawn.subAgentPlan().tasks()).hasSize(2);

        // Local mock HTTP server for MCP JSON-RPC + Tavily Search
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/mcp", ex -> {
            String reqBody = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            String resp = reqBody.contains("tools/list")
                    ? "{\"jsonrpc\":\"2.0\",\"id\":\"1\",\"result\":{\"tools\":[{\"name\":\"ping\",\"description\":\"Ping MCP\",\"inputSchema\":{\"type\":\"object\"}}]}}"
                    : "{\"jsonrpc\":\"2.0\",\"id\":\"1\",\"result\":{\"content\":[{\"type\":\"text\",\"text\":\"pong-from-mcp\"}]}}";
            byte[] bytes = resp.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, bytes.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(bytes);
            }
        });
        server.createContext("/tavily", ex -> {
            String resp = "{\"answer\":\"Yuki is awesome\",\"results\":[{\"title\":\"Doc\",\"url\":\"https://example.com\",\"content\":\"Details\"}]}";
            byte[] bytes = resp.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, bytes.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(bytes);
            }
        });
        server.start();
        try {
            int port = server.getAddress().getPort();
            CredentialCipher cipher = CredentialCipher.fromBase64(
                    Base64.getEncoder().encodeToString(new byte[32]), "v1");
            McpServerRepository mcpRepo = mock(McpServerRepository.class);
            McpServer mcpSrv = new McpServer(
                    UUID.randomUUID(), uid, "Demo MCP", "http",
                    "http://127.0.0.1:" + port + "/mcp", "[]",
                    cipher.encrypt("{\"X-Test\":\"1\"}").ciphertext(), "v1", true, true,
                    "[{\"name\":\"ping\",\"description\":\"Ping MCP\",\"inputSchema\":{\"type\":\"object\"}}]",
                    Instant.now(), Instant.now());
            when(mcpRepo.listByUser(uid, true)).thenReturn(List.of(mcpSrv));

            HttpMcpClient mcpClient = new HttpMcpClient(mcpRepo, cipher, null, MAPPER, true);
            assertThat(mcpClient.discoverToolsJson(mcpSrv)).contains("ping");
            List<ToolSpec> specs = mcpClient.listUserToolSpecs(uid);
            assertThat(specs).hasSize(1);
            ToolResult mcpRes = mcpClient.invokeQualifiedTool(uid, specs.get(0).name(), "{}");
            assertThat(mcpRes.error()).isFalse();
            assertThat(mcpRes.output()).isEqualTo("pong-from-mcp");

            TavilySearchTool tavily = new TavilySearchTool(
                    "tvly-test", "http://127.0.0.1:" + port + "/tavily", null, MAPPER);
            ToolResult searchRes = tavily.execute(mainCtx, "{\"query\":\"Yuki\"}");
            assertThat(searchRes.error()).isFalse();
            assertThat(searchRes.output()).contains("Yuki is awesome");
        } finally {
            server.stop(0);
        }
    }

    private static final class InMemoryToolCallRepo implements ToolCallRepository {
        private final Map<UUID, ToolCallRecord> rows = new ConcurrentHashMap<>();

        @Override
        public ToolCallRecord create(NewToolCall c) {
            ToolCallRecord rec = new ToolCallRecord(
                    c.id(), c.userId(), c.assistantId(), c.runId(), c.epoch(), c.stepNo(),
                    c.parentToolCallId(), c.programCallIndex(), c.providerCallId(), c.toolName(),
                    c.argumentsJson(), ToolCallStatus.RUNNING, ReviewDecisionType.SKIPPED,
                    "", "", 0, Instant.now(), null);
            rows.put(c.id(), rec);
            return rec;
        }

        @Override
        public boolean insertIfAbsent(NewToolCall c) {
            ToolCallRecord rec = new ToolCallRecord(
                    c.id(), c.userId(), c.assistantId(), c.runId(), c.epoch(), c.stepNo(),
                    c.parentToolCallId(), c.programCallIndex(), c.providerCallId(), c.toolName(),
                    c.argumentsJson(), ToolCallStatus.RUNNING, ReviewDecisionType.SKIPPED,
                    "", "", 0, Instant.now(), null);
            return rows.putIfAbsent(c.id(), rec) == null;
        }

        @Override
        public Optional<ToolCallRecord> findById(UUID id) {
            return Optional.ofNullable(rows.get(id));
        }

        @Override
        public void complete(UUID id, ToolCallStatus status, ReviewDecisionType rd, String rr, String out, int dur) {
            rows.computeIfPresent(id, (k, r) -> new ToolCallRecord(
                    r.id(), r.userId(), r.assistantId(), r.runId(), r.epoch(), r.stepNo(),
                    r.parentToolCallId(), r.programCallIndex(), r.providerCallId(), r.toolName(),
                    r.argumentsJson(), status, rd, rr, out, dur, r.startedAt(), Instant.now()));
        }

        @Override
        public List<ToolCallRecord> listByRunId(UUID userId, UUID runId) {
            return rows.values().stream().filter(r -> r.runId().equals(runId)).toList();
        }
    }
}
