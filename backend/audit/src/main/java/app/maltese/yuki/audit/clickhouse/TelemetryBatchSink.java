package app.maltese.yuki.audit.clickhouse;

import app.maltese.yuki.domain.telemetry.AuditLogRecord;
import app.maltese.yuki.domain.telemetry.LlmSpanRecord;
import app.maltese.yuki.domain.telemetry.ToolCallLogRecord;

import java.util.List;

/**
 * Batch sink abstraction implemented by {@link ClickHouseTelemetryWriter} for high-throughput
 * micro-batched OLAP persistence.
 */
public interface TelemetryBatchSink {

    void writeLlmSpans(List<LlmSpanRecord> spans);

    void writeToolCalls(List<ToolCallLogRecord> records);

    void writeAuditLogs(List<AuditLogRecord> records);
}
