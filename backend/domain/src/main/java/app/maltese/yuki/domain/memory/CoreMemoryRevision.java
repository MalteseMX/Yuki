package app.maltese.yuki.domain.memory;

import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.time.Instant;
import java.util.UUID;

public record CoreMemoryRevision(
        long rev,
        UUID userId,
        UUID assistantId,
        String sectionSlug,
        String entryKey,
        String op,
        String valueAfter,
        UUID sourceRunId,
        Integer sourceStepNo,
        CoreMemoryAuthor updatedBy,
        Instant createdAt
) {
    public CoreMemoryRevision {
        DomainPreconditions.requirePositive(rev, "rev");
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        DomainPreconditions.requireNonBlank(sectionSlug, "sectionSlug");
        DomainPreconditions.requireNonBlank(entryKey, "entryKey");
        DomainPreconditions.requireNonBlank(op, "op");
        valueAfter = valueAfter == null ? "" : valueAfter;
        DomainPreconditions.requireNonNull(updatedBy, "updatedBy");
        DomainPreconditions.requireNonNull(createdAt, "createdAt");
    }
}
