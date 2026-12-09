package app.maltese.yuki.common.kafka;

/**
 * Canonical Kafka topics and Debezium Outbox aggregate_type routing keys.
 *
 * <p>Debezium Outbox EventRouter routes {@code aggregate_type} to {@code yuki.${aggregate_type}}.
 */
public final class KafkaTopics {

    public static final String AGGREGATE_ASSISTANT_DISPATCH = "assistant.dispatch";
    public static final String AGGREGATE_MEMORY_INDEX = "memory.index";
    public static final String AGGREGATE_PUSH_OUTBOUND = "push.outbound";

    public static final String ASSISTANT_DISPATCH = "yuki.assistant.dispatch";
    public static final String ASSISTANT_DISPATCH_DLQ = "yuki.assistant.dispatch.dlq";

    public static final String MEMORY_INDEX = "yuki.memory.index";
    public static final String MEMORY_INDEX_DLQ = "yuki.memory.index.dlq";

    public static final String PUSH_OUTBOUND = "yuki.push.outbound";
    public static final String PUSH_OUTBOUND_DLQ = "yuki.push.outbound.dlq";

    public static final String TELEMETRY_RAW = "yuki.telemetry.raw";
    public static final String TELEMETRY_RAW_DLQ = "yuki.telemetry.raw.dlq";

    private KafkaTopics() {
    }
}
