package app.maltese.yuki.domain.agent;

import app.maltese.yuki.domain.shared.WireEnum;
import app.maltese.yuki.domain.shared.WireEnums;

public enum TriggerType implements WireEnum {
    USER_MESSAGE("user_message"),
    SCHEDULE("schedule"),
    WEBHOOK("webhook"),
    PROACTIVE("proactive"),
    SUBAGENT("subagent");

    private final String wireValue;

    TriggerType(String wireValue) {
        this.wireValue = wireValue;
    }

    @Override
    public String wireValue() {
        return wireValue;
    }

    public static TriggerType fromWire(String raw) {
        return WireEnums.fromWire(TriggerType.class, raw);
    }
}
