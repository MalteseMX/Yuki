package app.maltese.yuki.domain.memory;

import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Command payload describing one structured fact (subject -> predicate -> object) to upsert
 * into the per-assistant temporal knowledge graph.
 */
public record GraphFactUpsert(
        String subject,
        String subjectType,
        List<String> subjectAliases,
        List<String> subjectIdentifiers,
        String subjectSummary,
        String predicate,
        String object,
        String objectType,
        List<String> objectAliases,
        List<String> objectIdentifiers,
        String objectSummary,
        String fact,
        Instant validAt,
        List<UUID> supersedesEdgeIds
) {

    public GraphFactUpsert {
        DomainPreconditions.requireNonBlank(subject, "subject");
        subject = subject.trim();
        subjectType = (subjectType == null || subjectType.isBlank()) ? "concept" : subjectType.trim();
        subjectAliases = subjectAliases == null ? List.of() : List.copyOf(subjectAliases);
        subjectIdentifiers = subjectIdentifiers == null ? List.of() : List.copyOf(subjectIdentifiers);
        subjectSummary = subjectSummary == null ? "" : subjectSummary.trim();

        DomainPreconditions.requireNonBlank(predicate, "predicate");
        predicate = predicate.trim();

        DomainPreconditions.requireNonBlank(object, "object");
        object = object.trim();
        objectType = (objectType == null || objectType.isBlank()) ? "concept" : objectType.trim();
        objectAliases = objectAliases == null ? List.of() : List.copyOf(objectAliases);
        objectIdentifiers = objectIdentifiers == null ? List.of() : List.copyOf(objectIdentifiers);
        objectSummary = objectSummary == null ? "" : objectSummary.trim();

        DomainPreconditions.requireNonBlank(fact, "fact");
        fact = fact.trim();
        supersedesEdgeIds = supersedesEdgeIds == null ? List.of() : List.copyOf(supersedesEdgeIds);
    }
}
