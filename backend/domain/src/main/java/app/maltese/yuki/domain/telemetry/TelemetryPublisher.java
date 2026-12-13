package app.maltese.yuki.domain.telemetry;

/**
 * Best-effort asynchronous telemetry publisher emitting records onto {@code yuki.telemetry.raw}.
 */
public interface TelemetryPublisher {

    void publishLlmSpan(LlmSpanRecord record);

    void publishToolCall(ToolCallLogRecord record);

    void publishAudit(AuditLogRecord record);

    static TelemetryPublisher noop() {
        return new TelemetryPublisher() {
            @Override
            public void publishLlmSpan(LlmSpanRecord record) {
            }

            @Override
            public void publishToolCall(ToolCallLogRecord record) {
            }

            @Override
            public void publishAudit(AuditLogRecord record) {
            }
        };
    }
}
