package app.maltese.yuki.domain.browser;

import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.time.Instant;
import java.util.UUID;

public record NewBrowserTakeover(
        UUID id,
        UUID userId,
        UUID assistantId,
        UUID runId,
        UUID toolCallId,
        String reason,
        String instructions,
        Instant expiresAt
) {

    public NewBrowserTakeover {
        DomainPreconditions.requireNonNull(id, "id");
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        DomainPreconditions.requireNonNull(runId, "runId");
        DomainPreconditions.requireNonNull(toolCallId, "toolCallId");
        DomainPreconditions.requireNonBlank(reason, "reason");
        instructions = instructions == null ? "" : instructions;
        DomainPreconditions.requireNonNull(expiresAt, "expiresAt");
    }
}
