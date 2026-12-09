package app.maltese.yuki.worker.temporal;

/**
 * Signal delivered to {@link AssistantLoopWorkflow} when a user approves or denies a pending
 * sensitive tool approval card in the chat bubble.
 */
public class ApprovalDecisionSignal {

    public String approvalId;
    public String decision;
    public String comment;

    public ApprovalDecisionSignal() {
    }

    public ApprovalDecisionSignal(String approvalId, String decision, String comment) {
        this.approvalId = approvalId;
        this.decision = decision;
        this.comment = comment == null ? "" : comment;
    }
}
