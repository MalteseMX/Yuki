package app.maltese.yuki.worker.observability;

import app.maltese.yuki.domain.telemetry.LlmSpanRecord;
import app.maltese.yuki.domain.telemetry.ToolCallLogRecord;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

import java.time.Duration;

/**
 * Central Micrometer business metrics registry exposed on {@code /actuator/prometheus}
 * for Grafana dashboards and alerting.
 */
public final class YukiMetrics {

    private final MeterRegistry registry;

    public YukiMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    public void recordLlmSpan(LlmSpanRecord span) {
        if (registry == null || span == null) {
            return;
        }
        String model = safeTag(span.model());
        String outcome = safeTag(span.outcome());
        String source = safeTag(span.source());
        String role = safeTag(span.agentRole());

        Counter.builder("yuki.llm.requests")
                .tag("model", model)
                .tag("outcome", outcome)
                .tag("source", source)
                .tag("agent_role", role)
                .register(registry)
                .increment();

        if (span.ttftMs() > 0) {
            Timer.builder("yuki.llm.ttft")
                    .tag("model", model)
                    .publishPercentileHistogram(true)
                    .register(registry)
                    .record(Duration.ofMillis(span.ttftMs()));
        }
        if (span.durationMs() > 0) {
            Timer.builder("yuki.llm.duration")
                    .tag("model", model)
                    .tag("outcome", outcome)
                    .publishPercentileHistogram(true)
                    .register(registry)
                    .record(Duration.ofMillis(span.durationMs()));
        }

        incrementTokens(model, "input", span.inputTokens());
        incrementTokens(model, "cached", span.cachedTokens());
        incrementTokens(model, "output", span.outputTokens());
        incrementTokens(model, "reasoning", span.reasoningTokens());

        if (span.costMicros() > 0) {
            Counter.builder("yuki.llm.cost.micros")
                    .tag("model", model)
                    .tag("source", source)
                    .register(registry)
                    .increment(span.costMicros());
        }
    }

    public void recordToolCall(ToolCallLogRecord record) {
        if (registry == null || record == null) {
            return;
        }
        String tool = safeTag(record.toolName());
        String status = safeTag(record.status());
        String decision = safeTag(record.reviewDecision());

        Counter.builder("yuki.tool.calls")
                .tag("tool", tool)
                .tag("status", status)
                .tag("review_decision", decision)
                .register(registry)
                .increment();

        if (record.durationMs() > 0) {
            Timer.builder("yuki.tool.duration")
                    .tag("tool", tool)
                    .publishPercentileHistogram(true)
                    .register(registry)
                    .record(Duration.ofMillis(record.durationMs()));
        }
    }

    public void recordSinkFlushed(String table, int count) {
        if (registry == null || count <= 0) {
            return;
        }
        Counter.builder("yuki.telemetry.sink.flushed")
                .tag("table", safeTag(table))
                .register(registry)
                .increment(count);
    }

    public void recordSinkError(String table) {
        if (registry == null) {
            return;
        }
        Counter.builder("yuki.telemetry.sink.errors")
                .tag("table", safeTag(table))
                .register(registry)
                .increment();
    }

    private void incrementTokens(String model, String type, long tokens) {
        if (tokens <= 0) {
            return;
        }
        Counter.builder("yuki.llm.tokens")
                .tag("model", model)
                .tag("type", type)
                .register(registry)
                .increment(tokens);
    }

    private static String safeTag(String value) {
        return (value == null || value.isBlank()) ? "unknown" : value.trim();
    }
}
