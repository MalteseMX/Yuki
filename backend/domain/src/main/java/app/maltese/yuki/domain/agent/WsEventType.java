package app.maltese.yuki.domain.agent;

import app.maltese.yuki.domain.shared.WireEnum;
import app.maltese.yuki.domain.shared.WireEnums;

/**
 * Canonical server-to-client WebSocket frame event types transported on {@code /api/v1/ws}.
 */
public enum WsEventType implements WireEnum {
    PONG("pong"),
    MESSAGE_CREATED("message.created"),
    ASSISTANT_STATUS("assistant.status"),
    ASSISTANT_UNREAD_UPDATED("assistant.unread_updated"),
    ASSISTANT_DELETED("assistant.deleted"),
    RUN_STARTED("run.started"),
    RUN_TOOL_STARTED("run.tool.started"),
    RUN_TOOL_FINISHED("run.tool.finished"),
    SUBAGENT_STARTED("subagent.started"),
    SUBAGENT_PERMISSION_REQUESTED("subagent.permission_requested"),
    SUBAGENT_COMPLETED("subagent.completed"),
    APPROVAL_REQUESTED("approval.requested"),
    APPROVAL_RESOLVED("approval.resolved"),
    BROWSER_TAKEOVER_CHANGED("browser.takeover_changed"),
    RUN_COMPLETED("run.completed"),
    RUN_FAILED("run.failed"),
    RUN_CANCELLED("run.cancelled"),
    RUN_FORCE_STOPPED("run.force_stopped");

    private final String wireValue;

    WsEventType(String wireValue) {
        this.wireValue = wireValue;
    }

    @Override
    public String wireValue() {
        return wireValue;
    }

    public boolean isTerminalRunEvent() {
        return this == RUN_COMPLETED
                || this == RUN_FAILED
                || this == RUN_CANCELLED
                || this == RUN_FORCE_STOPPED;
    }

    public static WsEventType fromWire(String raw) {
        return WireEnums.fromWire(WsEventType.class, raw);
    }
}
