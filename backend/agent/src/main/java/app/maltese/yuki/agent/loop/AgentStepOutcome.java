package app.maltese.yuki.agent.loop;

import app.maltese.yuki.domain.agent.AgentRunStatus;

public enum AgentStepOutcome {
    CONTINUE_TOOL_LOOP,
    AWAITING_APPROVAL,
    SPAWN_SUBAGENTS,
    COMPLETED,
    CANCELLED,
    FORCE_STOPPED,
    INSUFFICIENT_CREDITS,
    FAILED;

    public AgentRunStatus toTerminalStatus() {
        return switch (this) {
            case COMPLETED -> AgentRunStatus.COMPLETED;
            case CANCELLED -> AgentRunStatus.CANCELLED;
            case FORCE_STOPPED -> AgentRunStatus.FORCE_STOPPED;
            case INSUFFICIENT_CREDITS -> AgentRunStatus.INSUFFICIENT_CREDITS;
            case FAILED -> AgentRunStatus.FAILED;
            case CONTINUE_TOOL_LOOP, AWAITING_APPROVAL, SPAWN_SUBAGENTS ->
                    throw new IllegalStateException(this + " is not terminal");
        };
    }
}
