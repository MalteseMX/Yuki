package app.maltese.yuki.domain.account;

import app.maltese.yuki.domain.shared.WireEnum;
import app.maltese.yuki.domain.shared.WireEnums;

public enum DevicePlatform implements WireEnum {
    IOS("ios"),
    ANDROID("android"),
    WEB("web");

    private final String wireValue;

    DevicePlatform(String wireValue) {
        this.wireValue = wireValue;
    }

    @Override
    public String wireValue() {
        return wireValue;
    }

    public static DevicePlatform fromWire(String raw) {
        return WireEnums.fromWire(DevicePlatform.class, raw);
    }
}
