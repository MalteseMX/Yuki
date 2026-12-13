package app.maltese.yuki.execution.tool;

import app.maltese.yuki.domain.shared.JsonObject;
import app.maltese.yuki.domain.telemetry.AuditLogRecord;
import app.maltese.yuki.domain.telemetry.LlmSpanRecord;
import app.maltese.yuki.domain.telemetry.TelemetryPublisher;
import app.maltese.yuki.domain.telemetry.ToolCallLogRecord;
import app.maltese.yuki.domain.tool.ProgramAccess;
import app.maltese.yuki.domain.tool.ToolAvcEvaluator;
import app.maltese.yuki.domain.tool.ToolExecContext;
import app.maltese.yuki.domain.tool.ToolHandler;
import app.maltese.yuki.domain.tool.ToolResult;
import app.maltese.yuki.domain.tool.ToolRisk;
import app.maltese.yuki.domain.tool.ToolSpec;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class ToolTelemetryEmissionTest {

    @Test
    void dispatcherEmitsToolTelemetryAndAuditRecordsForSuccessAndAvcDeny() {
        List<ToolCallLogRecord> toolLogs = new ArrayList<>();
        List<AuditLogRecord> auditLogs = new ArrayList<>();
        List<ToolCallLogRecord> observed = new ArrayList<>();

        TelemetryPublisher publisher = new TelemetryPublisher() {
            @Override
            public void publishLlmSpan(LlmSpanRecord record) {
            }

            @Override
            public void publishToolCall(ToolCallLogRecord record) {
                toolLogs.add(record);
            }

            @Override
            public void publishAudit(AuditLogRecord record) {
                auditLogs.add(record);
            }
        };

        DefaultToolRegistry registry = new DefaultToolRegistry();
        ToolSpec echoSpec = new ToolSpec(
                "echo_test",
                "Echoes text",
                new JsonObject("{\"type\":\"object\",\"properties\":{\"text\":{\"type\":\"string\"}}}"),
                ToolRisk.SAFE,
                ProgramAccess.READ);
        registry.register(new ToolHandler() {
            @Override
            public ToolSpec spec() {
                return echoSpec;
            }

            @Override
            public ToolResult execute(ToolExecContext ctx, String argumentsJson) {
                return ToolResult.ok("echoed");
            }
        });

        ToolAvcEvaluator avc = (userId, toolName, argsJson, callIndex) ->
                argsJson.contains("forbidden")
                        ? new ToolAvcEvaluator.Decision(ToolAvcEvaluator.Action.DENY, "deny_forbidden", "forbidden arg", 1L)
                        : new ToolAvcEvaluator.Decision(ToolAvcEvaluator.Action.ALLOW, "", "", 1L);

        DefaultToolDispatcher dispatcher = new DefaultToolDispatcher(
                registry, null, avc, null, null, null, null, null, null,
                new ObjectMapper(), publisher, observed::add);

        UUID runId = UUID.randomUUID();
        ToolExecContext okCtx = new ToolExecContext(
                UUID.randomUUID(), UUID.randomUUID(), runId, runId, 0, 1, 1, UUID.randomUUID(), "main", "test");
        ToolResult ok = dispatcher.execute(okCtx, "echo_test", "{\"text\":\"hello\"}", 0);
        assertThat(ok.error()).isFalse();

        ToolExecContext denyCtx = new ToolExecContext(
                okCtx.userId(), okCtx.assistantId(), runId, runId, 0, 1, 2, UUID.randomUUID(), "main", "test");
        ToolResult denied = dispatcher.execute(denyCtx, "echo_test", "{\"text\":\"forbidden\"}", 1);
        assertThat(denied.error()).isTrue();

        assertThat(toolLogs).hasSize(2);
        assertThat(observed).hasSize(2);
        assertThat(toolLogs.get(0).status()).isEqualTo("succeeded");
        assertThat(toolLogs.get(0).toolName()).isEqualTo("echo_test");
        assertThat(toolLogs.get(1).status()).isEqualTo("blocked_by_reviewer");
        assertThat(toolLogs.get(1).avcRule()).isEqualTo("deny_forbidden");

        assertThat(auditLogs).hasSize(1);
        assertThat(auditLogs.get(0).category()).isEqualTo("risk_avc");
        assertThat(auditLogs.get(0).outcome()).isEqualTo("denied");
    }
}
