package app.maltese.yuki.domain.memory;

import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Named entity node stored in the per-assistant Neo4j temporal knowledge graph.
 */
public record GraphEntity(
        UUID id,
        UUID userId,
        UUID assistantId,
        String name,
        String normalizedName,
        String entityType,
        List<String> aliases,
        List<String> searchAliases,
        List<String> identifiers,
        String summary,
        Instant createdAt,
        Instant updatedAt
) {

    public GraphEntity {
        DomainPreconditions.requireNonNull(id, "id");
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        DomainPreconditions.requireNonBlank(name, "name");
        normalizedName = (normalizedName == null || normalizedName.isBlank())
                ? name.trim().toLowerCase(java.util.Locale.ROOT)
                : normalizedName.trim();
        entityType = (entityType == null || entityType.isBlank()) ? "concept" : entityType.trim();
        aliases = aliases == null ? List.of() : List.copyOf(aliases);
        searchAliases = searchAliases == null ? List.of() : List.copyOf(searchAliases);
        identifiers = identifiers == null ? List.of() : List.copyOf(identifiers);
        summary = summary == null ? "" : summary.trim();
        DomainPreconditions.requireNonNull(createdAt, "createdAt");
        updatedAt = updatedAt == null ? createdAt : updatedAt;
    }
}
