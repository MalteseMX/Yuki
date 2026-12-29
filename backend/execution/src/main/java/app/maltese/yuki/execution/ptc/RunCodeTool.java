package app.maltese.yuki.execution.ptc;

import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.RawJson;
import app.maltese.yuki.domain.tool.PendingApprovalInfo;
import app.maltese.yuki.domain.tool.ProgramAccess;
import app.maltese.yuki.domain.tool.ProgramRuntimeClient;
import app.maltese.yuki.domain.tool.ToolDispatcher;
import app.maltese.yuki.domain.tool.ToolExecContext;
import app.maltese.yuki.domain.tool.ToolHandler;
import app.maltese.yuki.domain.tool.ToolRegistry;
import app.maltese.yuki.domain.tool.ToolResult;
import app.maltese.yuki.domain.tool.ToolRisk;
import app.maltese.yuki.domain.tool.ToolSpec;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/**
 * Programmatic Tool Calling (PTC) {@code run_code} tool. Executes sandboxed JavaScript inside
 * {@code sandbox/js_runtime} over gRPC, routing every nested tool call through
 * {@link ProgramJournal} (UUIDv5 idempotency + {@code outcome_unknown}) and {@link ToolDispatcher}.
 */
public final class RunCodeTool implements ToolHandler {

    public static final String TOOL_NAME = "run_code";

    public static final ToolSpec SPEC = new ToolSpec(
            TOOL_NAME,
            "Execute a sandboxed JavaScript program inside an isolated Deno/V8 runtime that orchestrates "
                    + "multiple allowed tools via `await tools.<name>(args)`, `await callTool(name, args)`, "
                    + "or parallel `await Promise.all([...])`, and returns a structured result.",
            new RawJson("""
                    {
                      "type": "object",
                      "properties": {
                        "code": { "type": "string", "description": "Async JavaScript body (supports top-level await, Promise.all, and return)." },
                        "timeoutMs": { "type": "integer", "description": "Optional timeout in milliseconds (500..60000)" }
                      },
                      "required": ["code"]
                    }
                    """),
            ToolRisk.REVIEW_REQUIRED,
            ProgramAccess.NONE);

    private final ProgramRuntimeClient runtimeClient;
    private final ProgramJournal journal;
    private final ToolRegistry registry;
    private final Supplier<ToolDispatcher> dispatcherSupplier;
    private final ObjectMapper mapper;

    public RunCodeTool(
            ProgramRuntimeClient runtimeClient,
            ProgramJournal journal,
            ToolRegistry registry,
            Supplier<ToolDispatcher> dispatcherSupplier,
            ObjectMapper mapper) {
        this.runtimeClient = DomainPreconditions.requireNonNull(runtimeClient, "runtimeClient");
        this.journal = DomainPreconditions.requireNonNull(journal, "journal");
        this.registry = DomainPreconditions.requireNonNull(registry, "registry");
        this.dispatcherSupplier = DomainPreconditions.requireNonNull(dispatcherSupplier, "dispatcherSupplier");
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
    }

    @Override
    public ToolSpec spec() {
        return SPEC;
    }

    @Override
    public ToolResult execute(ToolExecContext context, String argumentsJson) {
        JsonNode root = mapper.readTree(argumentsJson);
        String code = root.has("code") && !root.get("code").isNull() ? root.get("code").asString() : "";
        if (code.isBlank()) {
            return ToolResult.failed("code must not be blank");
        }
        long timeoutMs = root.has("timeoutMs") && root.get("timeoutMs").isNumber()
                ? root.get("timeoutMs").asLong()
                : 15_000L;

        List<String> availableTools = registry.listSpecs().stream()
                .filter(s -> s.programAccess() != ProgramAccess.NONE)
                .filter(s -> !TOOL_NAME.equals(s.name()))
                .filter(s -> !context.hasToolAllowlist() || context.allowedTools().contains(s.name()))
                .map(ToolSpec::name)
                .toList();

        Map<String, Object> plan = new LinkedHashMap<>();
        plan.put("parentToolCallId", context.toolCallId().toString());
        plan.put("availableTools", availableTools);
        plan.put("codeLength", code.length());
        journal.recordPlan(context.runId(), Math.max(1, context.stepNo()), mapper.writeValueAsString(plan));

        ProgramRuntimeClient.ProgramExecutionRequest req = new ProgramRuntimeClient.ProgramExecutionRequest(
                context.runId(),
                context.toolCallId(),
                code,
                availableTools,
                timeoutMs,
                20);

        ToolDispatcher dispatcher = dispatcherSupplier.get();
        AtomicReference<PendingApprovalInfo> pendingApprovalRef = new AtomicReference<>();
        ProgramRuntimeClient.ProgramExecutionResult execResult = runtimeClient.execute(req, (callIdx, toolName, argsJson) -> {
            if (!availableTools.contains(toolName)) {
                return ToolResult.failed("Tool not permitted inside PTC program: " + toolName);
            }
            ProgramJournal.Reservation res = journal.reserveToolCall(context, callIdx, toolName, argsJson);
            if (res.status() == ProgramJournal.ReservationStatus.REPLAY_CACHED) {
                return res.replayResult();
            }
            if (res.status() == ProgramJournal.ReservationStatus.OUTCOME_UNKNOWN) {
                return res.replayResult();
            }

            long t0 = System.currentTimeMillis();
            ToolExecContext childCtx = new ToolExecContext(
                    context.userId(),
                    context.assistantId(),
                    context.rootRunId(),
                    context.runId(),
                    context.depth(),
                    context.epoch(),
                    context.stepNo(),
                    res.childToolCallId(),
                    context.agentRole(),
                    context.recentGoal(),
                    context.allowedTools(),
                    null);
            ToolResult childResult = dispatcher.execute(childCtx, toolName, argsJson, callIdx);
            if (childResult.isAwaitingApproval()) {
                pendingApprovalRef.compareAndSet(null, childResult.pendingApproval());
                return ToolResult.failed("Awaiting user approval for tool: " + toolName);
            }
            journal.completeChildCall(res.childToolCallId(), childResult, System.currentTimeMillis() - t0);
            return childResult;
        });

        PendingApprovalInfo pending = pendingApprovalRef.get();
        if (pending != null) {
            return ToolResult.awaitingApproval(pending);
        }

        Map<String, Object> resultDoc = new LinkedHashMap<>();
        resultDoc.put("success", execResult.success());
        resultDoc.put("output", execResult.output());
        resultDoc.put("error", execResult.error());
        resultDoc.put("logs", execResult.logs());
        resultDoc.put("toolCallsExecuted", execResult.toolCallsExecuted());
        String serialized = mapper.writeValueAsString(resultDoc);
        journal.recordResult(context.runId(), Math.max(1, context.stepNo()), serialized);

        return execResult.success() ? ToolResult.ok(serialized) : ToolResult.failed(serialized);
    }
}
