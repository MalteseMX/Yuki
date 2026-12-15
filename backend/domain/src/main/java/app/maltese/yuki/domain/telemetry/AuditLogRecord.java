package app.maltese.yuki.domain.telemetry;

import app.maltese.yuki.common.id.UuidV7;
import java.time.Instant;
import java.util.UUID;

/**
 * Security & operational audit record persisted to ClickHouse {@code yuki.audit_log}.
 */
public record AuditLogRecord(
        UUID eventId,
        Instant occurredAt,
        UUID userId,
        String actorType,
        String actorId,
        String category,
        String action,
        String severity,
        String outcome,
        String resourceType,
        String resourceId,
        String metadataJson
) {

    public AuditLogRecord {
        eventId = eventId == null ? UuidV7.next() : eventId;
        occurredAt = occurredAt == null ? Instant.now() : occurredAt;
        actorType = (actorType == null || actorType.isBlank()) ? "system" : actorType;
        actorId = actorId == null ? "" : actorId;
        category = (category == null || category.isBlank()) ? "general" : category;
        action = (action == null || action.isBlank()) ? "unknown" : action;
        severity = (severity == null || severity.isBlank()) ? "info" : severity;
        outcome = (outcome == null || outcome.isBlank()) ? "success" : outcome;
        resourceType = resourceType == null ? "" : resourceType;
        resourceId = resourceId == null ? "" : resourceId;
        metadataJson = (metadataJson == null || metadataJson.isBlank()) ? "{}" : metadataJson;
    }
}
