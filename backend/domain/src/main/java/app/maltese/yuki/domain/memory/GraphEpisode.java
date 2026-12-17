package app.maltese.yuki.domain.memory;

import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Timeline milestone node ({@code :Episode}) in Neo4j linked sequentially via {@code :NEXT}
 * and to mentioned entities via {@code :MENTIONS}, carrying PostgreSQL {@code context_items}
 * range pointers for progressive recall.
 */
public record GraphEpisode(
        UUID id,
        UUID userId,
        UUID assistantId,
        String title,
        String summary,
        Instant startedAt,
        Instant endedAt,
        Integer epoch,
        Long startItemId,
        Long endItemId,
        Long startSeq,
        Long endSeq,
        List<String> runIds,
        List<String> mentionedEntities
) {

    public GraphEpisode {
        DomainPreconditions.requireNonNull(id, "id");
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        DomainPreconditions.requireNonBlank(title, "title");
        DomainPreconditions.requireNonBlank(summary, "summary");
        DomainPreconditions.requireNonNull(startedAt, "startedAt");
        endedAt = endedAt == null ? startedAt : endedAt;
        runIds = runIds == null ? List.of() : List.copyOf(runIds);
        mentionedEntities = mentionedEntities == null ? List.of() : List.copyOf(mentionedEntities);
    }
}
