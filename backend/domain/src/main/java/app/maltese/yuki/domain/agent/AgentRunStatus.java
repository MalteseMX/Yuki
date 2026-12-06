package app.maltese.yuki.domain.agent;

import app.maltese.yuki.domain.shared.WireEnum;
import app.maltese.yuki.domain.shared.WireEnums;

public enum AgentRunStatus implements WireEnum {
    RUNNING("running"),
    COMPLETED("completed"),
    FAILED("failed"),
    CANCELLED("cancelled"),
    FORCE_STOPPED("force_stopped"),
    INSUFFICIENT_CREDITS("insufficient_credits");

    private final String wireValue;

    AgentRunStatus(String wireValue) {
        this.wireValue = wireValue;
    }

    @Override
    public String wireValue() {
        return wireValue;
    }

    public boolean isTerminal() {
        return this != RUNNING;
    }

    public static AgentRunStatus fromWire(String raw) {
        return WireEnums.fromWire(AgentRunStatus.class, raw);
    }
}
