package app.maltese.yuki.domain.memory;

import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record CoreMemorySection(
        UUID id,
        UUID userId,
        UUID assistantId,
        String slug,
        String title,
        String description,
        int sortOrder,
        List<CoreMemoryEntry> entries,
        Instant createdAt
) {
    public CoreMemorySection {
        DomainPreconditions.requireNonNull(id, "id");
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        DomainPreconditions.requireNonBlank(slug, "slug");
        DomainPreconditions.requireNonBlank(title, "title");
        description = description == null ? "" : description;
        entries = entries == null ? List.of() : List.copyOf(entries);
        DomainPreconditions.requireNonNull(createdAt, "createdAt");
    }
}
