package app.maltese.yuki.domain.audit;

import app.maltese.yuki.common.id.UuidV7;
import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.util.UUID;

public record NewAuditEvent(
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
        String metadataJson
) {

    public NewAuditEvent {
        id = id == null ? UuidV7.next() : id;
        DomainPreconditions.requireNonBlank(actorType, "actorType");
        actorId = actorId == null ? "" : actorId;
        DomainPreconditions.requireNonBlank(category, "category");
        DomainPreconditions.requireNonBlank(action, "action");
        DomainPreconditions.requireNonBlank(severity, "severity");
        DomainPreconditions.requireNonBlank(outcome, "outcome");
        resourceType = resourceType == null ? "" : resourceType;
        resourceId = resourceId == null ? "" : resourceId;
        metadataJson = (metadataJson == null || metadataJson.isBlank()) ? "{}" : metadataJson;
    }
}
