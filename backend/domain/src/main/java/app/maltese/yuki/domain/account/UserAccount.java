package app.maltese.yuki.domain.account;

import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.JsonObject;

import java.time.Instant;
import java.util.UUID;

public record UserAccount(
        UUID id,
        String email,
        String passwordHash,
        String displayName,
        String timezone,
        AccountStatus status,
        JsonObject settingsJson,
        Instant createdAt,
        Instant updatedAt
) {

    public UserAccount {
        DomainPreconditions.requireNonNull(id, "id");
        DomainPreconditions.requireNonBlank(email, "email");
        DomainPreconditions.requireNonBlank(passwordHash, "passwordHash");
        DomainPreconditions.requireNonNull(displayName, "displayName");
        DomainPreconditions.requireNonBlank(timezone, "timezone");
        DomainPreconditions.requireNonNull(status, "status");
        DomainPreconditions.requireNonNull(settingsJson, "settingsJson");
        DomainPreconditions.requireNonNull(createdAt, "createdAt");
        DomainPreconditions.requireNonNull(updatedAt, "updatedAt");
    }
}
