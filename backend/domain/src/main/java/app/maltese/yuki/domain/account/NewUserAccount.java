package app.maltese.yuki.domain.account;

import app.maltese.yuki.domain.shared.DomainPreconditions;

public record NewUserAccount(
        String email,
        String passwordHash,
        String displayName,
        String timezone
) {

    public NewUserAccount {
        DomainPreconditions.requireNonBlank(email, "email");
        DomainPreconditions.requireNonBlank(passwordHash, "passwordHash");
        displayName = displayName == null ? "" : displayName;
        timezone = (timezone == null || timezone.isBlank()) ? "Asia/Shanghai" : timezone.trim();
    }
}
