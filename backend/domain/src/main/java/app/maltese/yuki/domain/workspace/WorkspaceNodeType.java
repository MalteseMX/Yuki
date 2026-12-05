package app.maltese.yuki.domain.workspace;

import app.maltese.yuki.domain.shared.WireEnum;
import app.maltese.yuki.domain.shared.WireEnums;

public enum WorkspaceNodeType implements WireEnum {
    FILE("file"),
    DIRECTORY("directory");

    private final String wireValue;

    WorkspaceNodeType(String wireValue) {
        this.wireValue = wireValue;
    }

    @Override
    public String wireValue() {
        return wireValue;
    }

    public static WorkspaceNodeType fromWire(String raw) {
        return WireEnums.fromWire(WorkspaceNodeType.class, raw);
    }
}
