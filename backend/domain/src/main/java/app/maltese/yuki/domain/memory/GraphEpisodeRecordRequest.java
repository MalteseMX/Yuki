package app.maltese.yuki.domain.memory;

import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.time.Instant;
import java.util.List;

public record GraphEpisodeRecordRequest(
        String title,
        String summary,
        List<String> mentionedEntities,
        Instant startedAt,
        Instant endedAt,
        Integer epoch,
        Long startItemId,
        Long endItemId,
        Long startSeq,
        Long endSeq,
        List<String> runIds
) {

    public GraphEpisodeRecordRequest {
        DomainPreconditions.requireNonBlank(title, "title");
        DomainPreconditions.requireNonBlank(summary, "summary");
        title = title.trim();
        summary = summary.trim();
        mentionedEntities = mentionedEntities == null ? List.of() : mentionedEntities.stream()
                .filter(s -> s != null && !s.isBlank())
                .map(String::trim)
                .distinct()
                .toList();
        runIds = runIds == null ? List.of() : runIds.stream()
                .filter(s -> s != null && !s.isBlank())
                .map(String::trim)
                .distinct()
                .toList();
    }
}
