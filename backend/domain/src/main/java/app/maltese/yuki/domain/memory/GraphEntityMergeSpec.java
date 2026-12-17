package app.maltese.yuki.domain.memory;

import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.util.List;

public record GraphEntityMergeSpec(
        String keep,
        List<String> merge
) {

    public GraphEntityMergeSpec {
        DomainPreconditions.requireNonBlank(keep, "keep");
        keep = keep.trim();
        merge = merge == null ? List.of() : merge.stream()
                .filter(s -> s != null && !s.isBlank())
                .map(String::trim)
                .distinct()
                .toList();
    }
}
