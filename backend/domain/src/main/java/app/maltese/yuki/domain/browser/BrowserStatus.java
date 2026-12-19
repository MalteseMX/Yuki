package app.maltese.yuki.domain.browser;

import app.maltese.yuki.domain.shared.WireEnum;
import app.maltese.yuki.domain.shared.WireEnums;

public enum BrowserStatus implements WireEnum {
    COLD("cold"),
    CREATING("creating"),
    INITIALIZING("initializing"),
    RUNNING("running"),
    PAUSING("pausing"),
    PAUSED("paused"),
    RESUMING("resuming"),
    DESTROYING("destroying"),
    DESTROYED("destroyed"),
    FAILED("failed");

    private final String wireValue;

    BrowserStatus(String wireValue) {
        this.wireValue = wireValue;
    }

    @Override
    public String wireValue() {
        return wireValue;
    }

    public static BrowserStatus fromWire(String raw) {
        return WireEnums.fromWire(BrowserStatus.class, raw);
    }
}
