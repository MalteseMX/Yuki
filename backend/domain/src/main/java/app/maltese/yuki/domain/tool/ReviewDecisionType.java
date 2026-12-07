package app.maltese.yuki.domain.tool;

import app.maltese.yuki.domain.shared.WireEnum;
import app.maltese.yuki.domain.shared.WireEnums;

public enum ReviewDecisionType implements WireEnum {
    SKIPPED("skipped"),
    ALLOW("allow"),
    DENY("deny");

    private final String wireValue;

    ReviewDecisionType(String wireValue) {
        this.wireValue = wireValue;
    }

    @Override
    public String wireValue() {
        return wireValue;
    }

    public static ReviewDecisionType fromWire(String raw) {
        return WireEnums.fromWire(ReviewDecisionType.class, raw);
    }
}
