package app.maltese.yuki.domain.account;

import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.JsonObject;

import java.time.Instant;
import java.util.UUID;

public record UserAccount(
        UUID id,
        String email,
        String username,
        String passwordHash,
        String displayName,
        UUID avatarAssetId,
        AccountStatus status,
        Instant emailVerifiedAt,
        String totpSecretEnc,
        boolean totpEnabled,
        String localDbKeyEnc,
        JsonObject settingsJson,
        Instant createdAt,
        Instant updatedAt,
        Instant deletedAt
) {

    public UserAccount {
        DomainPreconditions.requireNonNull(id, "id");
        DomainPreconditions.requireNonBlank(email, "email");
        DomainPreconditions.requireNonBlank(username, "username");
        passwordHash = passwordHash == null ? "" : passwordHash;
        displayName = displayName == null ? "" : displayName;
        DomainPreconditions.requireNonNull(status, "status");
        totpSecretEnc = totpSecretEnc == null ? "" : totpSecretEnc;
        localDbKeyEnc = localDbKeyEnc == null ? "" : localDbKeyEnc;
        settingsJson = settingsJson == null ? JsonObject.EMPTY_OBJECT : settingsJson;
        DomainPreconditions.requireNonNull(createdAt, "createdAt");
        DomainPreconditions.requireNonNull(updatedAt, "updatedAt");
    }

    public boolean hasPassword() {
        return !passwordHash.isBlank();
    }

    public boolean isEmailVerified() {
        return emailVerifiedAt != null;
    }
}
