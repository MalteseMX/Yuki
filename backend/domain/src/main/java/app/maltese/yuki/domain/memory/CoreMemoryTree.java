package app.maltese.yuki.domain.memory;

import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.util.List;
import java.util.UUID;

public record CoreMemoryTree(
        UUID assistantId,
        long latestRev,
        List<CoreMemorySection> sections
) {
    public CoreMemoryTree {
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        DomainPreconditions.requireNonNegative(latestRev, "latestRev");
        sections = sections == null ? List.of() : List.copyOf(sections);
    }
}
