package app.maltese.yuki.agent.telemetry;

import app.maltese.yuki.agent.llm.LlmGatewayException;
import app.maltese.yuki.domain.llm.LlmClient;
import app.maltese.yuki.domain.llm.LlmInputItem;
import app.maltese.yuki.domain.llm.LlmRequest;
import app.maltese.yuki.domain.llm.LlmResponse;
import app.maltese.yuki.domain.llm.LlmStreamListener;
import app.maltese.yuki.domain.shared.ReasoningEffort;
import app.maltese.yuki.domain.shared.TokenUsage;
import app.maltese.yuki.domain.telemetry.AuditLogRecord;
import app.maltese.yuki.domain.telemetry.LlmSpanRecord;
import app.maltese.yuki.domain.telemetry.TelemetryPublisher;
import app.maltese.yuki.domain.telemetry.ToolCallLogRecord;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TelemetryLlmClientTest {

    @Test
    void emitsSuccessSpanWithUsageAttributionAndSnapshot() {
        List<LlmSpanRecord> captured = new ArrayList<>();
        List<LlmSpanRecord> observed = new ArrayList<>();
        TelemetryPublisher publisher = new TelemetryPublisher() {
            @Override
            public void publishLlmSpan(LlmSpanRecord record) {
                captured.add(record);
            }

            @Override
            public void publishToolCall(ToolCallLogRecord record) {
            }

            @Override
            public void publishAudit(AuditLogRecord record) {
            }
        };

        LlmClient stub = (req, listener) -> new LlmResponse(
                "resp_123",
                List.of(LlmInputItem.assistantText("msg_1", "hello")),
                new TokenUsage(1000, 600, 150, 20),
                145L,
                820L);

        Clock fixed = Clock.fixed(Instant.parse("2026-12-16T12:00:00Z"), ZoneOffset.UTC);
        TelemetryLlmClient client = new TelemetryLlmClient(
                stub, publisher, null, new ObjectMapper(), true, observed::add, fixed);

        UUID userId = UUID.randomUUID();
        UUID assistantId = UUID.randomUUID();
        UUID rootRunId = UUID.randomUUID();
        UUID subRunId = UUID.randomUUID();
        LlmRequest req = new LlmRequest(
                "gpt-5", "be concise", List.of(LlmInputItem.userText("hi")), List.of(),
                2048, ReasoningEffort.HIGH, "k", true, userId, assistantId, subRunId, 2,
                "subagent", true, "idem-1", rootRunId, rootRunId, "subagent");

        LlmResponse resp = client.streamResponse(req, LlmStreamListener.NOOP);
        assertThat(resp.responseId()).isEqualTo("resp_123");
        assertThat(captured).hasSize(1);
        assertThat(observed).hasSize(1);

        LlmSpanRecord span = captured.get(0);
        assertThat(span.userId()).isEqualTo(userId);
        assertThat(span.assistantId()).isEqualTo(assistantId);
        assertThat(span.rootRunId()).isEqualTo(rootRunId);
        assertThat(span.runId()).isEqualTo(subRunId);
        assertThat(span.parentRunId()).isEqualTo(rootRunId);
        assertThat(span.agentRole()).isEqualTo("subagent");
        assertThat(span.ttftMs()).isEqualTo(145L);
        assertThat(span.durationMs()).isEqualTo(820L);
        assertThat(span.inputTokens()).isEqualTo(1000L);
        assertThat(span.cachedTokens()).isEqualTo(600L);
        assertThat(span.outcome()).isEqualTo("success");
        assertThat(span.statusCode()).isEqualTo(200);
        assertThat(span.rawPayloadJson()).contains("resp_123").contains("be concise");
    }

    @Test
    void emitsErrorSpanOnGatewayFailureAndSwallowsTelemetryExceptions() {
        List<LlmSpanRecord> captured = new ArrayList<>();
        TelemetryPublisher failingOnSecond = new TelemetryPublisher() {
            @Override
            public void publishLlmSpan(LlmSpanRecord record) {
                captured.add(record);
                throw new IllegalStateException("kafka temporarily unavailable");
            }

            @Override
            public void publishToolCall(ToolCallLogRecord record) {
            }

            @Override
            public void publishAudit(AuditLogRecord record) {
            }
        };

        LlmClient failingDelegate = (req, listener) -> {
            throw new LlmGatewayException("upstream timeout", 504, true);
        };

        TelemetryLlmClient client = new TelemetryLlmClient(
                failingDelegate, failingOnSecond, null, new ObjectMapper(), false);

        LlmRequest req = new LlmRequest(
                "gpt-5", "hi", List.of(), List.of(), 1024, ReasoningEffort.LOW,
                "k", true, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 1,
                "chat", true, "idem-2");

        assertThatThrownBy(() -> client.streamResponse(req, LlmStreamListener.NOOP))
                .isInstanceOf(LlmGatewayException.class)
                .hasMessageContaining("upstream timeout");

        assertThat(captured).hasSize(1);
        assertThat(captured.get(0).outcome()).isEqualTo("error");
        assertThat(captured.get(0).statusCode()).isEqualTo(504);
        assertThat(captured.get(0).errorType()).isEqualTo("LlmGatewayException");
        assertThat(captured.get(0).rawPayloadJson()).isNull();
    }
}
