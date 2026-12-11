package app.maltese.yuki.agent.loop;

import app.maltese.yuki.domain.shared.TokenUsage;
import app.maltese.yuki.domain.tool.PendingApprovalInfo;
import app.maltese.yuki.domain.tool.SubAgentSpawnPlan;

import java.util.List;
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
        String errorMessage,
        List<PendingToolCallApproval> pendingApprovals,
        PendingSubAgentSpawn pendingSubAgentSpawn
) {

    public record PendingToolCallApproval(String providerCallId, PendingApprovalInfo approval) {
    }

    public record PendingSubAgentSpawn(String providerCallId, UUID toolCallId, SubAgentSpawnPlan plan) {
    }

    public AgentStepResult {
        usage = usage == null ? TokenUsage.ZERO : usage;
        assistantText = assistantText == null ? "" : assistantText;
        pendingApprovals = pendingApprovals == null ? List.of() : List.copyOf(pendingApprovals);
    }

    public AgentStepResult(
            AgentStepOutcome outcome,
            int stepNo,
            int epoch,
            int toolCallsExecuted,
            UUID persistedMessageId,
            Long persistedMessageSeq,
            TokenUsage usage,
            String assistantText,
            String errorCode,
            String errorMessage) {
        this(outcome, stepNo, epoch, toolCallsExecuted, persistedMessageId, persistedMessageSeq,
                usage, assistantText, errorCode, errorMessage, List.of(), null);
    }

    public static AgentStepResult terminal(
            AgentStepOutcome outcome,
            int stepNo,
            int epoch,
            String errorCode,
            String errorMessage) {
        return new AgentStepResult(outcome, stepNo, epoch, 0, null, null, TokenUsage.ZERO, "",
                errorCode, errorMessage, List.of(), null);
    }
}
