package app.maltese.yuki.domain.billing;

import app.maltese.yuki.domain.shared.WireEnum;
import app.maltese.yuki.domain.shared.WireEnums;

public enum CreditLedgerKind implements WireEnum {
    GRANT("grant"),
    USAGE("usage"),
    ADJUSTMENT("adjustment"),
    REVERSAL("reversal");

    private final String wireValue;

    CreditLedgerKind(String wireValue) {
        this.wireValue = wireValue;
    }

    @Override
    public String wireValue() {
        return wireValue;
    }

    public static CreditLedgerKind fromWire(String raw) {
        return WireEnums.fromWire(CreditLedgerKind.class, raw);
    }
}
