package app.maltese.yuki.domain.admin;

import java.util.List;

public record AdminRunTrace(
        AdminRunSummary run,
        List<AdminToolCallSummary> toolCalls,
        List<AdminRunSummary> childRuns,
        List<AdminApprovalSummary> approvals
) {
    public AdminRunTrace {
        toolCalls = toolCalls == null ? List.of() : List.copyOf(toolCalls);
        childRuns = childRuns == null ? List.of() : List.copyOf(childRuns);
        approvals = approvals == null ? List.of() : List.copyOf(approvals);
    }
}
