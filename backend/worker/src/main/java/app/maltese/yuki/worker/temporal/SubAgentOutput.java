package app.maltese.yuki.worker.temporal;

public class SubAgentOutput {

    public String taskId;
    public String subRunId;
    public boolean completed;
    public String summary;
    public String error;
    public int stepsExecuted;
    public String requestedPermissionTool;
    public String requestedPermissionReason;

    public SubAgentOutput() {
    }

    public SubAgentOutput(
            String taskId,
            String subRunId,
            boolean completed,
            String summary,
            String error,
            int stepsExecuted,
            String requestedPermissionTool,
            String requestedPermissionReason) {
        this.taskId = taskId;
        this.subRunId = subRunId;
        this.completed = completed;
        this.summary = summary;
        this.error = error;
        this.stepsExecuted = stepsExecuted;
        this.requestedPermissionTool = requestedPermissionTool;
        this.requestedPermissionReason = requestedPermissionReason;
    }
}
