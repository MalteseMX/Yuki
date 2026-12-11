package app.maltese.yuki.worker.temporal;

public class ApprovalResolutionInput {

    public String userId;
    public String assistantId;
    public String rootRunId;
    public String runId;
    public int epoch;
    public int stepNo;
    public String approvalId;
    public String toolCallId;
    public String providerCallId;
    public String toolName;
    public String argumentsJson;
    public String recentGoal;
    public int callIndex;
    public String decision;
    public String comment;

    public ApprovalResolutionInput() {
    }
}
