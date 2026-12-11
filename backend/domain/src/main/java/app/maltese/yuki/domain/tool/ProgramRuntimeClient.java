package app.maltese.yuki.domain.tool;

import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.util.List;
import java.util.UUID;

/**
 * Port implemented by {@code execution} to run sandboxed JavaScript programs over gRPC
 * ({@code sandbox/js_runtime}) with bidirectional tool callback execution.
 */
public interface ProgramRuntimeClient {

    record ProgramExecutionRequest(
            UUID runId,
            UUID parentToolCallId,
            String code,
            List<String> availableTools,
            long timeoutMs,
            int maxToolCalls
    ) {
        public ProgramExecutionRequest {
            DomainPreconditions.requireNonNull(runId, "runId");
            DomainPreconditions.requireNonNull(parentToolCallId, "parentToolCallId");
            DomainPreconditions.requireNonBlank(code, "code");
            availableTools = availableTools == null ? List.of() : List.copyOf(availableTools);
            timeoutMs = Math.max(500L, Math.min(60_000L, timeoutMs <= 0 ? 15_000L : timeoutMs));
            maxToolCalls = Math.max(1, Math.min(50, maxToolCalls <= 0 ? 20 : maxToolCalls));
        }
    }

    record ProgramExecutionResult(
            boolean success,
            String output,
            String error,
            List<String> logs,
            int toolCallsExecuted
    ) {
        public ProgramExecutionResult {
            output = output == null ? "" : output;
            error = error == null ? "" : error;
            logs = logs == null ? List.of() : List.copyOf(logs);
        }
    }

    @FunctionalInterface
    interface ToolCallback {
        ToolResult invoke(int callIndex, String toolName, String argumentsJson);
    }

    ProgramExecutionResult execute(ProgramExecutionRequest request, ToolCallback callback);
}
