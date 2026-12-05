package app.maltese.yuki.common.event;

import java.time.Instant;
import java.util.UUID;

/**
 * Versioned event envelope shared across Kafka producers and consumers.
 *
 * <p>{@code userId} and {@code traceId} are nullable for system-level events. Serialization stays
 * outside {@code common}.
 */
public record EventEnvelope<T>(
        UUID eventId,
        EventType eventType,
        int schemaVersion,
        Instant occurredAt,
        EventProducer producer,
        UUID userId,
        String traceId,
        T payload
) {

    public EventEnvelope {
        if (eventId == null) {
            throw new IllegalArgumentException("eventId must not be null");
        }
        if (eventType == null) {
            throw new IllegalArgumentException("eventType must not be null");
        }
        if (schemaVersion < 1) {
            throw new IllegalArgumentException("schemaVersion must be positive");
        }
        if (occurredAt == null) {
            throw new IllegalArgumentException("occurredAt must not be null");
        }
        if (producer == null) {
            throw new IllegalArgumentException("producer must not be null");
        }
        if (payload == null) {
            throw new IllegalArgumentException("payload must not be null");
        }
    }
}
