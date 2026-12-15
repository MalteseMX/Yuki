package app.maltese.yuki.domain.outbox;

import app.maltese.yuki.common.id.UuidV7;
import app.maltese.yuki.common.event.EventType;
import app.maltese.yuki.common.event.SchemaVersion;
import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.util.UUID;

/**
 * Transactional outbox record written via same-tx INSERT + DELETE for Debezium WAL capture.
 */
public record OutboxEvent(
        UUID id,
        String aggregateType,
        String aggregateId,
        String partitionKey,
        EventType eventType,
        int schemaVersion,
        UUID userId,
        String traceId,
        String payload
) {

    public OutboxEvent {
        id = id == null ? UuidV7.next() : id;
        DomainPreconditions.requireNonBlank(aggregateType, "aggregateType");
        DomainPreconditions.requireNonBlank(aggregateId, "aggregateId");
        DomainPreconditions.requireNonBlank(partitionKey, "partitionKey");
        DomainPreconditions.requireNonNull(eventType, "eventType");
        schemaVersion = schemaVersion <= 0 ? SchemaVersion.V1 : schemaVersion;
        traceId = traceId == null ? "" : traceId;
        DomainPreconditions.requireNonBlank(payload, "payload");
    }
}
