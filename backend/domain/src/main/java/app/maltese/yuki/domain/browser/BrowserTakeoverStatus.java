package app.maltese.yuki.domain.browser;

import app.maltese.yuki.domain.shared.WireEnum;
import app.maltese.yuki.domain.shared.WireEnums;

public enum BrowserTakeoverStatus implements WireEnum {
    PENDING("pending"),
    COMPLETED("completed"),
    CANCELLED("cancelled"),
    EXPIRED("expired");

    private final String wireValue;

    BrowserTakeoverStatus(String wireValue) {
        this.wireValue = wireValue;
    }

    @Override
    public String wireValue() {
        return wireValue;
    }

    public static BrowserTakeoverStatus fromWire(String value) {
        return WireEnums.fromWire(BrowserTakeoverStatus.class, value);
    }
}
