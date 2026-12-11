package app.maltese.yuki.domain.memory;

import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.util.List;
import java.util.UUID;

public record NewEpisodicMemory(
        UUID userId,
        UUID assistantId,
        UUID sourceRunId,
        String content,
        List<String> tags,
        int importance,
        UUID supersedesId
) {
    public NewEpisodicMemory {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        DomainPreconditions.requireNonBlank(content, "content");
        tags = tags == null ? List.of() : List.copyOf(tags);
        importance = Math.max(1, Math.min(5, importance <= 0 ? 3 : importance));
    }
}
