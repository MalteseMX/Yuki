package app.maltese.yuki.domain.tool;

import app.maltese.yuki.domain.shared.WireEnum;
import app.maltese.yuki.domain.shared.WireEnums;

public enum ToolRisk implements WireEnum {
    SAFE("safe"),
    REVIEW_REQUIRED("review_required");

    private final String wireValue;

    ToolRisk(String wireValue) {
        this.wireValue = wireValue;
    }

    @Override
    public String wireValue() {
        return wireValue;
    }

    public static ToolRisk fromWire(String raw) {
        return WireEnums.fromWire(ToolRisk.class, raw);
    }
}
