package app.maltese.yuki.domain.account;

import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.JsonObject;

public record NewUserAccount(
        String email,
        String username,
        String passwordHash,
        String displayName,
        String localDbKeyEnc,
        JsonObject settingsJson
) {

    public NewUserAccount {
        DomainPreconditions.requireNonBlank(email, "email");
        DomainPreconditions.requireNonBlank(username, "username");
        passwordHash = passwordHash == null ? "" : passwordHash;
        displayName = displayName == null ? "" : displayName;
        localDbKeyEnc = localDbKeyEnc == null ? "" : localDbKeyEnc;
        settingsJson = settingsJson == null ? JsonObject.EMPTY_OBJECT : settingsJson;
    }
}
