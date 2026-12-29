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
}
