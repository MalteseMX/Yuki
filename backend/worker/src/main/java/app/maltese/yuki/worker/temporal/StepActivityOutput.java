package app.maltese.yuki.worker.temporal;

import java.util.ArrayList;
import java.util.List;

public class StepActivityOutput {

    public static class PendingApprovalPayload {
        public String providerCallId;
        public String approvalId;
        public String toolCallId;
        public String toolName;
        public String argumentsJson;
        public String argumentsSha256;
        public long expiresAtEpochMs;

        public PendingApprovalPayload() {
        }
    }

    public static class SubAgentTaskPayload {
        public String taskId;
        public String goal;
        public String systemPrompt;
        public List<String> allowedTools = new ArrayList<>();
        public int maxSteps = 6;

        public SubAgentTaskPayload() {
        }
    }

    public static class PendingSubAgentPayload {
        public String providerCallId;
        public String toolCallId;
        public String mode = "parallel";
        public List<SubAgentTaskPayload> tasks = new ArrayList<>();

        public PendingSubAgentPayload() {
        }
    }

    public String outcome;
    public int stepNo;
    public int epoch;
    public int toolCallsExecuted;
    public String errorCode;
    public String errorMessage;
    public List<PendingApprovalPayload> pendingApprovals = new ArrayList<>();
    public PendingSubAgentPayload pendingSubAgentSpawn;

    public StepActivityOutput() {
    }

    public StepActivityOutput(
            String outcome,
            int stepNo,
            int epoch,
            int toolCallsExecuted,
            String errorCode,
            String errorMessage) {
        this.outcome = outcome;
        this.stepNo = stepNo;
        this.epoch = epoch;
        this.toolCallsExecuted = toolCallsExecuted;
        this.errorCode = errorCode;
        this.errorMessage = errorMessage;
    }
}
