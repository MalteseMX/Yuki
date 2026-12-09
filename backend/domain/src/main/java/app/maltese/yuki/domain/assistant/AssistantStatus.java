package app.maltese.yuki.domain.assistant;

import app.maltese.yuki.domain.shared.WireEnum;
import app.maltese.yuki.domain.shared.WireEnums;

public enum AssistantStatus implements WireEnum {
    IDLE("idle"),
    TYPING("typing"),
    RUNNING_TOOL("running_tool"),
    COMPACTING("compacting");

    private final String wireValue;

    AssistantStatus(String wireValue) {
        this.wireValue = wireValue;
    }

    @Override
    public String wireValue() {
        return wireValue;
    }

    public static AssistantStatus fromWire(String raw) {
        return WireEnums.fromWire(AssistantStatus.class, raw);
    }
}
