package app.maltese.yuki.domain.audit;

import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.time.Instant;
import java.util.UUID;

/**
 * High-priority security audit event persisted in {@code audit_events}.
 */
public record AuditEvent(
        UUID id,
        UUID userId,
        String actorType,
        String actorId,
        String category,
        String action,
        String severity,
        String outcome,
        String resourceType,
        String resourceId,
        String metadataJson,
        Instant occurredAt
) {

    public AuditEvent {
        DomainPreconditions.requireNonNull(id, "id");
        DomainPreconditions.requireNonBlank(actorType, "actorType");
        actorId = actorId == null ? "" : actorId;
        DomainPreconditions.requireNonBlank(category, "category");
        DomainPreconditions.requireNonBlank(action, "action");
        DomainPreconditions.requireNonBlank(severity, "severity");
        DomainPreconditions.requireNonBlank(outcome, "outcome");
        resourceType = resourceType == null ? "" : resourceType;
        resourceId = resourceId == null ? "" : resourceId;
        metadataJson = (metadataJson == null || metadataJson.isBlank()) ? "{}" : metadataJson;
        DomainPreconditions.requireNonNull(occurredAt, "occurredAt");
    }
}
