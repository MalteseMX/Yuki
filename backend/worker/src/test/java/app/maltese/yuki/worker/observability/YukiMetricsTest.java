package app.maltese.yuki.worker.observability;

import app.maltese.yuki.domain.telemetry.LlmSpanRecord;
import app.maltese.yuki.domain.telemetry.ToolCallLogRecord;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class YukiMetricsTest {

    @Test
    void recordsLlmSpanAndToolCallCounters() {
        SimpleMeterRegistry meters = new SimpleMeterRegistry();
        YukiMetrics metrics = new YukiMetrics(meters);

        UUID userId = UUID.randomUUID();
        UUID assistantId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();

        LlmSpanRecord span = new LlmSpanRecord(
                UUID.randomUUID(), Instant.now(), userId, assistantId, runId, runId, null,
                "main", 1, "chat", null, "gpt-5", "medium", 200, "success", null,
                110, 750, 1000, 600, 200, 30, 4200, true, null, null, 0L, 0, null);
        ToolCallLogRecord toolCall = new ToolCallLogRecord(
                UUID.randomUUID(), Instant.now(), userId, assistantId, runId, runId,
                "main", "memory_graph_search", false, "succeeded", "skipped", null, 45, null);

        metrics.recordLlmSpan(span);
        metrics.recordToolCall(toolCall);

        assertThat(meters.find("yuki.llm.requests").tag("model", "gpt-5").counter().count()).isEqualTo(1.0);
        assertThat(meters.find("yuki.llm.tokens").tag("type", "cached").counter().count()).isEqualTo(600.0);
        assertThat(meters.find("yuki.llm.cost.micros").counter().count()).isEqualTo(4200.0);
        assertThat(meters.find("yuki.tool.calls").tag("tool", "memory_graph_search").counter().count()).isEqualTo(1.0);
    }
}
