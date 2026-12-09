package app.maltese.yuki.common.kafka;

/**
 * Canonical Kafka consumer group IDs for Yuki worker consumers.
 */
public final class KafkaConsumerGroups {

    public static final String ASSISTANT_DISPATCHER = "yuki-assistant-dispatcher";
    public static final String MEMORY_INDEXER = "yuki-memory-indexer";
    public static final String PUSH_SENDER = "yuki-push-sender";
    public static final String CLICKHOUSE_SINK = "yuki-clickhouse-sink";

    private KafkaConsumerGroups() {
    }
}
