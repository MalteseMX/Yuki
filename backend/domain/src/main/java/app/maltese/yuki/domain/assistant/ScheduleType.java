package app.maltese.yuki.domain.assistant;

import app.maltese.yuki.domain.shared.WireEnum;
import app.maltese.yuki.domain.shared.WireEnums;

public enum ScheduleType implements WireEnum {
    CRON("cron"),
    ONCE("once"),
    INTERVAL("interval");

    private final String wireValue;

    ScheduleType(String wireValue) {
        this.wireValue = wireValue;
    }

    @Override
    public String wireValue() {
        return wireValue;
    }

    public static ScheduleType fromWire(String raw) {
        return WireEnums.fromWire(ScheduleType.class, raw);
    }
}
