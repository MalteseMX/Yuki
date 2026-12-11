package app.maltese.yuki.domain.memory;

import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.time.Instant;
import java.util.List;

public record MemorySearchHit(
        String source,
        String id,
        double score,
        String title,
        String content,
        List<String> tags,
        Integer epoch,
        Instant createdAt
) {
    public MemorySearchHit {
        DomainPreconditions.requireNonBlank(source, "source");
        DomainPreconditions.requireNonBlank(id, "id");
        title = title == null ? "" : title;
        content = content == null ? "" : content;
        tags = tags == null ? List.of() : List.copyOf(tags);
    }
}
