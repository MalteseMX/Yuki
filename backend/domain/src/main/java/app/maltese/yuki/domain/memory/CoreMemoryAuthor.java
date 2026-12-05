package app.maltese.yuki.domain.memory;

import app.maltese.yuki.domain.shared.WireEnum;
import app.maltese.yuki.domain.shared.WireEnums;

public enum CoreMemoryAuthor implements WireEnum {
    MAIN_AGENT("main_agent"),
    MEMORY_CURATOR("memory_curator"),
    USER("user"),
    WORKSPACE_SYNC("workspace_sync");

    private final String wireValue;

    CoreMemoryAuthor(String wireValue) {
        this.wireValue = wireValue;
    }

    @Override
    public String wireValue() {
        return wireValue;
    }

    public static CoreMemoryAuthor fromWire(String raw) {
        return WireEnums.fromWire(CoreMemoryAuthor.class, raw);
    }
}
