package app.maltese.yuki.execution.ptc;

import app.maltese.yuki.domain.shared.JsonObject;
import app.maltese.yuki.domain.tool.NewToolCall;
import app.maltese.yuki.domain.tool.ProgramAccess;
import app.maltese.yuki.domain.tool.ReviewDecisionType;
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
import app.maltese.yuki.execution.tool.DefaultToolDispatcher;
import app.maltese.yuki.execution.tool.DefaultToolRegistry;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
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

class GrpcJsRuntimeClientTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void executesParallelCallbacksOverGrpcAndReplaysFromProgramJournal() throws Exception {
        Path binary = resolveJsRuntimeBinary();
        Process process = new ProcessBuilder(binary.toString(), "--addr", "127.0.0.1:0")
                .redirectErrorStream(false)
                .start();
        try {
            String address = readListeningAddress(process);

            InMemoryToolCallRepository callRepo = new InMemoryToolCallRepository();
            ProgramJournal journal = new ProgramJournal(null, callRepo);
            DefaultToolRegistry registry = new DefaultToolRegistry();

            AtomicInteger priceCallCount = new AtomicInteger();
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
                    priceCallCount.incrementAndGet();
                    parallelLatch.countDown();
                    try {
                        // Proves Promise.all runs both callbacks concurrently across Deno/V8 and Java virtual threads.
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
            try (GrpcJsRuntimeClient grpcClient = new GrpcJsRuntimeClient(address)) {
                RunCodeTool runCodeTool = new RunCodeTool(grpcClient, journal, registry, dispatcherRef::get, MAPPER);
                registry.register(runCodeTool);
                DefaultToolDispatcher dispatcher = new DefaultToolDispatcher(
                        registry, callRepo, null, (ctx, toolName, args) -> ToolReviewer.ReviewDecision.allowed("ok"), MAPPER);
                dispatcherRef.set(dispatcher);

                UUID userId = UUID.randomUUID();
                UUID assistantId = UUID.randomUUID();
                UUID runId = UUID.randomUUID();
                UUID parentCallId = UUID.randomUUID();
                ToolExecContext context = new ToolExecContext(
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

                ToolResult first = dispatcher.execute(context, RunCodeTool.TOOL_NAME, scriptArgs, 0);
                assertThat(first.error()).isFalse();
                assertThat(first.output()).contains("\\\"sum\\\":150");
                assertThat(priceCallCount.get()).isEqualTo(2);

                // Re-running with the same parentCallId replays from ProgramJournal without re-invoking get_price.
                ToolResult replayed = runCodeTool.execute(context, scriptArgs);
                assertThat(replayed.error()).isFalse();
                assertThat(replayed.output()).contains("\\\"sum\\\":150");
                assertThat(priceCallCount.get()).isEqualTo(2);
            }
        } finally {
            process.destroyForcibly();
            process.waitFor(3, TimeUnit.SECONDS);
        }
    }

    @Test
    void marksIncompleteReservedChildCallAsOutcomeUnknownOnRetry() {
        InMemoryToolCallRepository callRepo = new InMemoryToolCallRepository();
        ProgramJournal journal = new ProgramJournal(null, callRepo);

        UUID userId = UUID.randomUUID();
        UUID assistantId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        UUID crashedParentCallId = UUID.randomUUID();
        ToolExecContext crashedContext = new ToolExecContext(
                userId, assistantId, runId, runId, 0, 1, 2, crashedParentCallId, "main", "crash recovery");

        ProgramJournal.Reservation initial = journal.reserveToolCall(crashedContext, 1, "get_price", "{}");
        assertThat(initial.status()).isEqualTo(ProgramJournal.ReservationStatus.EXECUTE_NOW);

        // Without calling complete(), a retry observes RUNNING and transitions the child call to OUTCOME_UNKNOWN.
        ProgramJournal.Reservation retry = journal.reserveToolCall(crashedContext, 1, "get_price", "{}");
        assertThat(retry.status()).isEqualTo(ProgramJournal.ReservationStatus.OUTCOME_UNKNOWN);
        assertThat(callRepo.findById(initial.childToolCallId()).orElseThrow().status())
                .isEqualTo(ToolCallStatus.OUTCOME_UNKNOWN);
    }

    private static Path resolveJsRuntimeBinary() {
        Path unixBinary = Path.of("../../sandbox/js_runtime/target/debug/js_runtime").toAbsolutePath().normalize();
        Path winBinary = Path.of("../../sandbox/js_runtime/target/debug/js_runtime.exe").toAbsolutePath().normalize();
        Path binary = Files.isExecutable(winBinary) ? winBinary : unixBinary;
        assertThat(Files.isExecutable(binary))
                .as("Expected compiled Rust js_runtime binary at " + unixBinary + " or " + winBinary)
                .isTrue();
        return binary;
    }

    private static String readListeningAddress(Process process) throws Exception {
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String listenLine = reader.readLine();
            assertThat(listenLine).isNotNull().startsWith("LISTENING ");
            return listenLine.substring("LISTENING ".length()).trim();
        }
    }

    private static final class InMemoryToolCallRepository implements ToolCallRepository {
        private final Map<UUID, ToolCallRecord> rows = new ConcurrentHashMap<>();

        @Override
        public ToolCallRecord create(NewToolCall call) {
            ToolCallRecord record = toRunningRecord(call);
            rows.put(call.id(), record);
            return record;
        }

        @Override
        public boolean insertIfAbsent(NewToolCall call) {
            return rows.putIfAbsent(call.id(), toRunningRecord(call)) == null;
        }

        @Override
        public Optional<ToolCallRecord> findById(UUID id) {
            return Optional.ofNullable(rows.get(id));
        }

        @Override
        public void complete(
                UUID id,
                ToolCallStatus status,
                ReviewDecisionType reviewDecision,
                String reviewReason,
                String output,
                int durationMs) {
            rows.computeIfPresent(id, (key, existing) -> new ToolCallRecord(
                    existing.id(), existing.userId(), existing.assistantId(), existing.runId(),
                    existing.epoch(), existing.stepNo(), existing.parentToolCallId(), existing.programCallIndex(),
                    existing.providerCallId(), existing.toolName(), existing.argumentsJson(),
                    status, reviewDecision, reviewReason, output, durationMs, existing.startedAt(), Instant.now()));
        }

        @Override
        public List<ToolCallRecord> listByRunId(UUID userId, UUID runId) {
            return rows.values().stream().filter(record -> record.runId().equals(runId)).toList();
        }

        private static ToolCallRecord toRunningRecord(NewToolCall call) {
            return new ToolCallRecord(
                    call.id(), call.userId(), call.assistantId(), call.runId(), call.epoch(), call.stepNo(),
                    call.parentToolCallId(), call.programCallIndex(), call.providerCallId(), call.toolName(),
                    call.argumentsJson(), ToolCallStatus.RUNNING, ReviewDecisionType.SKIPPED,
                    "", "", 0, Instant.now(), null);
        }
    }
}
