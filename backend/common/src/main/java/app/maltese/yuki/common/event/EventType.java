package app.maltese.yuki.common.event;

/**
 * Canonical asynchronous event types transported over Kafka and Debezium Outbox.
 */
public enum EventType {
    CONVERSATION_MESSAGE_CREATED("conversation.message.created"),
    CONVERSATION_RUN_CANCEL("conversation.run.cancel"),
    CONVERSATION_COMPACT_REQUESTED("conversation.compact.requested"),
    MEMORY_INDEX_UPSERT("memory.index.upsert"),
    MEMORY_INDEX_DELETE("memory.index.delete"),
    CHANNEL_OUTBOUND_SEND("channel.outbound.send"),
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
