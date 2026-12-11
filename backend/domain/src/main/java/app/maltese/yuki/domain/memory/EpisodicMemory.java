package app.maltese.yuki.domain.memory;

import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record EpisodicMemory(
        UUID id,
        UUID userId,
        UUID assistantId,
        UUID sourceRunId,
        String content,
        List<String> tags,
        int importance,
        UUID supersedesId,
        Instant invalidatedAt,
        Instant createdAt,
        Instant updatedAt
) {
    public EpisodicMemory {
        DomainPreconditions.requireNonNull(id, "id");
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        DomainPreconditions.requireNonBlank(content, "content");
        tags = tags == null ? List.of() : List.copyOf(tags);
        if (importance < 1 || importance > 5) {
            throw new IllegalArgumentException("importance must be between 1 and 5: " + importance);
        }
        DomainPreconditions.requireNonNull(createdAt, "createdAt");
        DomainPreconditions.requireNonNull(updatedAt, "updatedAt");
    }

    public boolean isActive() {
        return invalidatedAt == null;
    }
}
