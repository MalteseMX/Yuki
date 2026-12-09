package app.maltese.yuki.common.kafka;

import java.util.UUID;

/**
 * Deterministic Kafka partition key builders to preserve ordering per assistant or user.
 */
public final class KafkaPartitionKeys {

    private KafkaPartitionKeys() {
    }

    public static String forAssistant(UUID assistantId) {
        if (assistantId == null) {
            throw new IllegalArgumentException("assistantId must not be null");
        }
        return assistantId.toString();
    }

    public static String forUser(UUID userId) {
        if (userId == null) {
            throw new IllegalArgumentException("userId must not be null");
        }
        return userId.toString();
    }
}
