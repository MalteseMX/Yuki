package app.maltese.yuki.domain.account;

import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.RawJson;

public record NewUserAccount(
        String email,
        String username,
        String passwordHash,
        String displayName,
        String localDbKeyEnc,
        RawJson settingsJson
) {

    public NewUserAccount {
        DomainPreconditions.requireNonBlank(email, "email");
        DomainPreconditions.requireNonBlank(username, "username");
        passwordHash = passwordHash == null ? "" : passwordHash;
        displayName = displayName == null ? "" : displayName;
        localDbKeyEnc = localDbKeyEnc == null ? "" : localDbKeyEnc;
        settingsJson = settingsJson == null ? RawJson.EMPTY_OBJECT : settingsJson;
    }
}
