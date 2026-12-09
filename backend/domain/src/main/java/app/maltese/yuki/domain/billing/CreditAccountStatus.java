package app.maltese.yuki.domain.billing;

import app.maltese.yuki.domain.shared.WireEnum;
import app.maltese.yuki.domain.shared.WireEnums;

public enum CreditAccountStatus implements WireEnum {
    ACTIVE("active"),
    FROZEN("frozen");

    private final String wireValue;

    CreditAccountStatus(String wireValue) {
        this.wireValue = wireValue;
    }

    @Override
    public String wireValue() {
        return wireValue;
    }

    public static CreditAccountStatus fromWire(String raw) {
        return WireEnums.fromWire(CreditAccountStatus.class, raw);
    }
}
