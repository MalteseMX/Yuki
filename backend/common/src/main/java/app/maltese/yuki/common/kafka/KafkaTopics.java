package app.maltese.yuki.common.kafka;

/**
 * Canonical Kafka topics and Debezium Outbox aggregate_type routing keys.
 *
 * <p>Debezium Outbox EventRouter routes {@code aggregate_type} to {@code yuki.${aggregate_type}}.
 */
public final class KafkaTopics {

    public static final String AGGREGATE_CONVERSATION_DISPATCH = "conversation.dispatch";
    public static final String AGGREGATE_MEMORY_INDEX = "memory.index";
    public static final String AGGREGATE_CHANNEL_OUTBOUND = "channel.outbound";

    public static final String CONVERSATION_DISPATCH = "yuki.conversation.dispatch";
    public static final String CONVERSATION_DISPATCH_DLQ = "yuki.conversation.dispatch.dlq";

    public static final String MEMORY_INDEX = "yuki.memory.index";
    public static final String MEMORY_INDEX_DLQ = "yuki.memory.index.dlq";

    public static final String CHANNEL_OUTBOUND = "yuki.channel.outbound";
    public static final String CHANNEL_OUTBOUND_DLQ = "yuki.channel.outbound.dlq";

    public static final String TELEMETRY_RAW = "yuki.telemetry.raw";
    public static final String TELEMETRY_RAW_DLQ = "yuki.telemetry.raw.dlq";

    private KafkaTopics() {
    }
}
