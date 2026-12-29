package app.maltese.yuki.domain.browser;

import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.time.Instant;
import java.util.UUID;

public record BrowserTakeover(
        UUID id,
        UUID userId,
        UUID assistantId,
        UUID runId,
        UUID toolCallId,
        String reason,
        String instructions,
        BrowserTakeoverStatus status,
        String resolutionNote,
        Instant expiresAt,
        Instant resolvedAt,
        Instant createdAt
) {

    /** Sentinel {@code toolCallId} marking a human-initiated interrupt takeover (vs. agent tool call). */
    public static final UUID USER_INTERRUPT_TOOL_CALL_ID = new UUID(0L, 0L);

    /** Sentinel {@code runId} used when the user claims manual browser control while no run is active. */
    public static final UUID NO_ACTIVE_RUN_ID = new UUID(0L, 0L);

    public static final String USER_INTERRUPT_REASON = "user_interrupt";

    public BrowserTakeover {
        DomainPreconditions.requireNonNull(id, "id");
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        DomainPreconditions.requireNonNull(runId, "runId");
        DomainPreconditions.requireNonNull(toolCallId, "toolCallId");
        DomainPreconditions.requireNonBlank(reason, "reason");
        instructions = instructions == null ? "" : instructions;
        status = status == null ? BrowserTakeoverStatus.PENDING : status;
        resolutionNote = resolutionNote == null ? "" : resolutionNote;
        DomainPreconditions.requireNonNull(expiresAt, "expiresAt");
        DomainPreconditions.requireNonNull(createdAt, "createdAt");
    }

    public boolean isUserInitiated() {
        return USER_INTERRUPT_TOOL_CALL_ID.equals(toolCallId);
    }

    public String initiatedBy() {
        return isUserInitiated() ? "user" : "agent";
    }
}
