package app.maltese.yuki.domain.desktop;

import app.maltese.yuki.common.id.UuidV7;
import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.time.Instant;
import java.util.UUID;

/**
 * Per-assistant cloud desktop sandbox state persisted in {@code desktop_sandboxes}.
 */
public record DesktopSandbox(
        UUID id,
        UUID userId,
        UUID assistantId,
        String externalId,
        String templateId,
        DesktopStatus status,
        String errorMessage,
        String dekWrapped,
        String envdTokenEnc,
        String trafficTokenEnc,
        Instant lastStartedAt,
        Instant pausedAt,
        Instant lastBackupAt,
        Instant createdAt,
        Instant updatedAt
) {

    public DesktopSandbox {
        DomainPreconditions.requireNonNull(id, "id");
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        externalId = externalId == null ? "" : externalId.trim();
        templateId = templateId == null ? "" : templateId.trim();
        status = status == null ? DesktopStatus.COLD : status;
        errorMessage = errorMessage == null ? "" : errorMessage;
        dekWrapped = dekWrapped == null ? "" : dekWrapped;
        envdTokenEnc = envdTokenEnc == null ? "" : envdTokenEnc;
        trafficTokenEnc = trafficTokenEnc == null ? "" : trafficTokenEnc;
        DomainPreconditions.requireNonNull(createdAt, "createdAt");
        DomainPreconditions.requireNonNull(updatedAt, "updatedAt");
    }

    public static DesktopSandbox cold(UUID userId, UUID assistantId, String templateId, Instant now) {
        return new DesktopSandbox(
                UuidV7.next(),
                userId,
                assistantId,
                "",
                templateId == null ? "" : templateId,
                DesktopStatus.COLD,
                "",
                "",
                "",
                "",
                null,
                null,
                null,
                now,
                now);
    }
}
