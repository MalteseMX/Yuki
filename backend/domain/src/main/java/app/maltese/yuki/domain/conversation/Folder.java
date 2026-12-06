package app.maltese.yuki.domain.conversation;

import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.time.Instant;
import java.util.UUID;

public record Folder(
        UUID id,
        UUID userId,
        String name,
        String icon,
        int sortOrder,
        Instant createdAt,
        Instant updatedAt
) {

    public Folder {
        DomainPreconditions.requireNonNull(id, "id");
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonBlank(name, "name");
        icon = icon == null ? "" : icon;
        DomainPreconditions.requireNonNull(createdAt, "createdAt");
        DomainPreconditions.requireNonNull(updatedAt, "updatedAt");
    }
}
