package app.maltese.yuki.domain.tool;

import app.maltese.yuki.domain.shared.WireEnum;

public enum SubAgentSpawnMode implements WireEnum {
    PARALLEL("parallel"),
    SEQUENTIAL("sequential");

    private final String wireValue;

    SubAgentSpawnMode(String wireValue) {
        this.wireValue = wireValue;
    }

    @Override
    public String wireValue() {
        return wireValue;
    }

    public static SubAgentSpawnMode fromWire(String raw) {
        if (raw == null || raw.isBlank()) {
            return PARALLEL;
        }
        for (SubAgentSpawnMode mode : values()) {
            if (mode.wireValue.equalsIgnoreCase(raw.trim())) {
                return mode;
            }
        }
        throw new IllegalArgumentException("Unknown SubAgentSpawnMode: " + raw);
    }
}
