package app.maltese.yuki.agent.loop;

import app.maltese.yuki.domain.shared.TokenUsage;

import java.util.UUID;

/**
 * Outcome of a single cognitive step returned to the Temporal workflow orchestrator.
 */
public record AgentStepResult(
        AgentStepOutcome outcome,
        int stepNo,
        int epoch,
        int toolCallsExecuted,
        UUID persistedMessageId,
        Long persistedMessageSeq,
        TokenUsage usage,
        String assistantText,
        String errorCode,
        String errorMessage
) {

    public AgentStepResult {
        usage = usage == null ? TokenUsage.ZERO : usage;
        assistantText = assistantText == null ? "" : assistantText;
    }

    public static AgentStepResult terminal(
            AgentStepOutcome outcome,
            int stepNo,
            int epoch,
            String errorCode,
            String errorMessage) {
        return new AgentStepResult(outcome, stepNo, epoch, 0, null, null, TokenUsage.ZERO, "", errorCode, errorMessage);
    }
}
