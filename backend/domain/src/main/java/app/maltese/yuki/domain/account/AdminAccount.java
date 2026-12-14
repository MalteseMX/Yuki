package app.maltese.yuki.domain.account;

import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.time.Instant;
import java.util.UUID;

public record AdminAccount(
        UUID id,
        String email,
        String passwordHash,
        String displayName,
        AdminRole role,
        AccountStatus status,
        String totpSecretEnc,
        boolean totpEnabled,
        String totpPendingSecretEnc,
        Instant createdAt,
        Instant updatedAt
) {

    public AdminAccount {
        DomainPreconditions.requireNonNull(id, "id");
        DomainPreconditions.requireNonBlank(email, "email");
        DomainPreconditions.requireNonBlank(passwordHash, "passwordHash");
        displayName = displayName == null ? "" : displayName;
        DomainPreconditions.requireNonNull(role, "role");
        DomainPreconditions.requireNonNull(status, "status");
        DomainPreconditions.requireNonNull(createdAt, "createdAt");
        DomainPreconditions.requireNonNull(updatedAt, "updatedAt");
    }

    public AdminAccount(
            UUID id,
            String email,
            String passwordHash,
            String displayName,
            AdminRole role,
            AccountStatus status,
            String totpSecretEnc,
            Instant createdAt,
            Instant updatedAt) {
        this(
                id, email, passwordHash, displayName, role, status,
                totpSecretEnc, totpSecretEnc != null && !totpSecretEnc.isBlank(), null,
                createdAt, updatedAt);
    }
}
