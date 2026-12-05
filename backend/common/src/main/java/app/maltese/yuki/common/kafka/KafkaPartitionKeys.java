package app.maltese.yuki.common.kafka;

import java.util.UUID;

/**
 * Deterministic Kafka partition key builders to preserve ordering per conversation or user.
 */
public final class KafkaPartitionKeys {

    private KafkaPartitionKeys() {
    }

    public static String forConversation(UUID conversationId) {
        if (conversationId == null) {
            throw new IllegalArgumentException("conversationId must not be null");
        }
        return conversationId.toString();
    }

    public static String forUser(UUID userId) {
        if (userId == null) {
            throw new IllegalArgumentException("userId must not be null");
        }
        return userId.toString();
    }
}
