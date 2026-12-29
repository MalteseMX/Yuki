package app.maltese.yuki.domain.telemetry;

import java.util.List;

/**
 * Batch sink port for high-throughput micro-batched OLAP telemetry persistence.
 */
public interface TelemetryBatchSink {

    void writeLlmSpans(List<LlmSpanRecord> spans);

    void writeToolCalls(List<ToolCallLogRecord> records);

    void writeAuditLogs(List<AuditLogRecord> records);
}
