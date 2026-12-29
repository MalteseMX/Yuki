package app.maltese.yuki.domain.tool;

import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.util.List;
import java.util.UUID;

/**
 * Normalized outcome of a single tool invocation.
 */
public record ToolResult(
        String output,
        boolean error,
        List<UUID> inspectAssetIds,
        List<InspectMediaRef> inspectMedia,
        PendingApprovalInfo pendingApproval,
        SubAgentSpawnPlan subAgentPlan
) {

    public ToolResult {
        output = output == null ? "" : output;
        inspectAssetIds = inspectAssetIds == null ? List.of() : List.copyOf(inspectAssetIds);
        inspectMedia = inspectMedia == null ? List.of() : List.copyOf(inspectMedia);
    }

    public ToolResult(
            String output,
            boolean error,
            List<UUID> inspectAssetIds,
            PendingApprovalInfo pendingApproval,
            SubAgentSpawnPlan subAgentPlan) {
        this(output, error, inspectAssetIds, List.of(), pendingApproval, subAgentPlan);
    }

    public ToolResult(String output, boolean error, List<UUID> inspectAssetIds) {
        this(output, error, inspectAssetIds, List.of(), null, null);
    }

    public static ToolResult ok(String output) {
        return new ToolResult(output, false, List.of(), List.of(), null, null);
    }

    public static ToolResult okWithMedia(String output, List<InspectMediaRef> media) {
        List<InspectMediaRef> safe = media == null ? List.of() : List.copyOf(media);
        List<UUID> ids = safe.stream().map(InspectMediaRef::assetId).toList();
        return new ToolResult(output, false, ids, safe, null, null);
    }

    public static ToolResult failed(String output) {
        return new ToolResult(output, true, List.of(), List.of(), null, null);
    }

    public static ToolResult awaitingApproval(PendingApprovalInfo pendingApproval) {
        DomainPreconditions.requireNonNull(pendingApproval, "pendingApproval");
        return new ToolResult(
                "Awaiting user approval (" + pendingApproval.approvalId() + "): " + pendingApproval.userSummary(),
                false,
                List.of(),
                List.of(),
                pendingApproval,
                null);
    }

    public static ToolResult spawnSubAgents(SubAgentSpawnPlan plan) {
        DomainPreconditions.requireNonNull(plan, "plan");
        return new ToolResult(
                "Spawning " + plan.tasks().size() + " sub-agent(s) in " + plan.mode().wireValue() + " mode",
                false,
                List.of(),
                List.of(),
                null,
                plan);
    }

    public List<InspectMediaRef> resolvedInspectMedia() {
        if (!inspectMedia.isEmpty()) {
            return inspectMedia;
        }
        if (inspectAssetIds.isEmpty()) {
            return List.of();
        }
        return inspectAssetIds.stream()
                .map(id -> InspectMediaRef.of(id, "image/png", ""))
                .toList();
    }

    public boolean isAwaitingApproval() {
        return pendingApproval != null;
    }

    public boolean isSpawningSubAgents() {
        return subAgentPlan != null;
    }
}
