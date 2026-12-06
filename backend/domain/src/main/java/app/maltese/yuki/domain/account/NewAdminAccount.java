package app.maltese.yuki.domain.account;

import app.maltese.yuki.domain.shared.DomainPreconditions;

public record NewAdminAccount(
        String email,
        String passwordHash,
        String displayName,
        AdminRole role
) {

    public NewAdminAccount {
        DomainPreconditions.requireNonBlank(email, "email");
        DomainPreconditions.requireNonBlank(passwordHash, "passwordHash");
        displayName = displayName == null ? "" : displayName;
        role = role == null ? AdminRole.ADMIN : role;
    }
}
