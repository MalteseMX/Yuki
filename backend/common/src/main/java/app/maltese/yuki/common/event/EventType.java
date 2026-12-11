package app.maltese.yuki.common.event;

/**
 * Canonical asynchronous event types transported over Kafka and Debezium Outbox.
 */
public enum EventType {
    ASSISTANT_MESSAGE_CREATED("assistant.message.created"),
    ASSISTANT_SCHEDULE_SYNC("assistant.schedule.sync"),
    ASSISTANT_SCHEDULE_TRIGGERED("assistant.schedule.triggered"),
    ASSISTANT_WEBHOOK_TRIGGERED("assistant.webhook.triggered"),
    ASSISTANT_RUN_CANCEL("assistant.run.cancel"),
    ASSISTANT_APPROVAL_DECIDED("assistant.approval.decided"),
    ASSISTANT_COMPACT_REQUESTED("assistant.compact.requested"),
    MEMORY_INDEX_UPSERT("memory.index.upsert"),
    MEMORY_INDEX_DELETE("memory.index.delete"),
    PUSH_OUTBOUND_SEND("push.outbound.send"),
    TELEMETRY_LLM_SPAN("telemetry.llm_span"),
    TELEMETRY_TOOL_CALL("telemetry.tool_call"),
    TELEMETRY_AUDIT("telemetry.audit");

    private final String wireValue;

    EventType(String wireValue) {
        this.wireValue = wireValue;
    }

    public String wireValue() {
        return wireValue;
    }

    public static EventType fromWireValue(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("event type must not be blank");
        }
        for (EventType candidate : values()) {
            if (candidate.wireValue.equals(raw)) {
                return candidate;
            }
        }
        throw new IllegalArgumentException("unknown event type: " + raw);
    }
}
