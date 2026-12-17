package app.maltese.yuki.domain.memory;

import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.time.Instant;
import java.util.UUID;

/**
 * Bitemporal {@code :RELATES_TO} fact edge between two entities in Neo4j, carrying
 * PostgreSQL {@code context_items} recall anchors ({@code sourceRunId}, {@code sourceEpoch},
 * {@code sourceItemId}).
 */
public record GraphEdge(
        UUID id,
        UUID userId,
        UUID assistantId,
        UUID sourceEntityId,
        String sourceEntityName,
        UUID targetEntityId,
        String targetEntityName,
        String predicate,
        String fact,
        Instant validAt,
        Instant invalidAt,
        Instant createdAt,
        Instant expiredAt,
        String invalidationReason,
        UUID sourceRunId,
        Integer sourceEpoch,
        Long sourceItemId
) {

    public GraphEdge {
        DomainPreconditions.requireNonNull(id, "id");
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        DomainPreconditions.requireNonNull(sourceEntityId, "sourceEntityId");
        sourceEntityName = sourceEntityName == null ? "" : sourceEntityName.trim();
        DomainPreconditions.requireNonNull(targetEntityId, "targetEntityId");
        targetEntityName = targetEntityName == null ? "" : targetEntityName.trim();
        DomainPreconditions.requireNonBlank(predicate, "predicate");
        DomainPreconditions.requireNonBlank(fact, "fact");
        DomainPreconditions.requireNonNull(createdAt, "createdAt");
        validAt = validAt == null ? createdAt : validAt;
        invalidationReason = invalidationReason == null ? "" : invalidationReason.trim();
    }

    public boolean isActive() {
        return invalidAt == null && expiredAt == null;
    }
}
