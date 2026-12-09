package app.maltese.yuki.domain.desktop;

import app.maltese.yuki.domain.shared.WireEnum;
import app.maltese.yuki.domain.shared.WireEnums;

public enum DesktopStatus implements WireEnum {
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

    DesktopStatus(String wireValue) {
        this.wireValue = wireValue;
    }

    @Override
    public String wireValue() {
        return wireValue;
    }

    public static DesktopStatus fromWire(String raw) {
        return WireEnums.fromWire(DesktopStatus.class, raw);
    }
}
