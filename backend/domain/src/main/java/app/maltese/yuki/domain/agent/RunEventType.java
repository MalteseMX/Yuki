package app.maltese.yuki.domain.agent;

import app.maltese.yuki.domain.shared.WireEnum;
import app.maltese.yuki.domain.shared.WireEnums;

/**
 * Canonical SSE event names for both per-run streams and user-global streams.
 */
public enum RunEventType implements WireEnum {
    RUN_STARTED("run.started"),
    RUN_STEP_STARTED("run.step.started"),
    RUN_COMPACTED("run.compacted"),
    RUN_REASONING_DELTA("run.reasoning.delta"),
    RUN_MESSAGE_DELTA("run.message.delta"),
    RUN_TOOL_STARTED("run.tool.started"),
    RUN_TOOL_REVIEWED("run.tool.reviewed"),
    RUN_TOOL_FINISHED("run.tool.finished"),
    SUBAGENT_STARTED("subagent.started"),
    SUBAGENT_COMPLETED("subagent.completed"),
    RUN_MESSAGE_COMPLETED("run.message.completed"),
    RUN_COMPLETED("run.completed"),
    WORKSPACE_TREE_CHANGED("workspace.tree.changed"),
    CONVERSATION_UPDATED("conversation.updated"),
    SCHEDULE_TRIGGERED("schedule.triggered"),
    CREDIT_UPDATED("credit.updated");

    private final String wireValue;

    RunEventType(String wireValue) {
        this.wireValue = wireValue;
    }

    @Override
    public String wireValue() {
        return wireValue;
    }

    public boolean isTerminalRunEvent() {
        return this == RUN_COMPLETED;
    }

    public static RunEventType fromWire(String raw) {
        return WireEnums.fromWire(RunEventType.class, raw);
    }
}
