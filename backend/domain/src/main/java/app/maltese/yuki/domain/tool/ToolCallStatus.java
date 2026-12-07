package app.maltese.yuki.domain.tool;

import app.maltese.yuki.domain.shared.WireEnum;
import app.maltese.yuki.domain.shared.WireEnums;

public enum ToolCallStatus implements WireEnum {
    RUNNING("running"),
    SUCCEEDED("succeeded"),
    FAILED("failed"),
    BLOCKED_BY_REVIEWER("blocked_by_reviewer"),
    OUTCOME_UNKNOWN("outcome_unknown");

    private final String wireValue;

    ToolCallStatus(String wireValue) {
        this.wireValue = wireValue;
    }

    @Override
    public String wireValue() {
        return wireValue;
    }

    public static ToolCallStatus fromWire(String raw) {
        return WireEnums.fromWire(ToolCallStatus.class, raw);
    }
}
