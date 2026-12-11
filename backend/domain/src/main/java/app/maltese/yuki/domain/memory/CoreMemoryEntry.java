package app.maltese.yuki.domain.memory;

import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.time.Instant;
import java.util.UUID;

public record CoreMemoryEntry(
        UUID id,
        UUID userId,
        UUID assistantId,
        UUID sectionId,
        String entryKey,
        String content,
        long rev,
        CoreMemoryAuthor updatedBy,
        Instant updatedAt
) {
    public CoreMemoryEntry {
        DomainPreconditions.requireNonNull(id, "id");
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        DomainPreconditions.requireNonNull(sectionId, "sectionId");
        DomainPreconditions.requireNonBlank(entryKey, "entryKey");
        content = content == null ? "" : content;
        DomainPreconditions.requirePositive(rev, "rev");
        DomainPreconditions.requireNonNull(updatedBy, "updatedBy");
        DomainPreconditions.requireNonNull(updatedAt, "updatedAt");
    }
}
