package app.maltese.yuki.domain.conversation;

import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.util.UUID;

public record NewFolder(
        UUID userId,
        String name,
        String icon,
        int sortOrder
) {

    public NewFolder {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonBlank(name, "name");
        icon = icon == null ? "" : icon;
    }
}
