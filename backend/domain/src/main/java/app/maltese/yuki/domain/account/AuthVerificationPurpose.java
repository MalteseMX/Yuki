package app.maltese.yuki.domain.account;

import app.maltese.yuki.domain.shared.WireEnum;
import app.maltese.yuki.domain.shared.WireEnums;

public enum AuthVerificationPurpose implements WireEnum {
    EMAIL_VERIFY("email_verify"),
    PASSWORD_RESET("password_reset");

    private final String wireValue;

    AuthVerificationPurpose(String wireValue) {
        this.wireValue = wireValue;
    }

    @Override
    public String wireValue() {
        return wireValue;
    }

    public static AuthVerificationPurpose fromWire(String raw) {
        return WireEnums.fromWire(AuthVerificationPurpose.class, raw);
    }
}
