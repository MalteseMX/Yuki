package app.maltese.yuki.domain.browser;

import app.maltese.yuki.common.id.UuidV7;
import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.time.Instant;
import java.util.UUID;

/**
 * Per-assistant browser sandbox state persisted in {@code browser_sandboxes}.
 */
public record BrowserSandbox(
        UUID id,
        UUID userId,
        UUID assistantId,
        String externalId,
        String templateId,
        BrowserStatus status,
        String errorMessage,
        String dekWrapped,
        String envdTokenEnc,
        String trafficTokenEnc,
        Instant lastStartedAt,
        Instant lastActiveAt,
        Instant pausedAt,
        Instant lastBackupAt,
        Instant createdAt,
        Instant updatedAt
) {

    public BrowserSandbox(
            UUID id,
            UUID userId,
            UUID assistantId,
            String externalId,
            String templateId,
            BrowserStatus status,
            String errorMessage,
            String dekWrapped,
            String envdTokenEnc,
            String trafficTokenEnc,
            Instant lastStartedAt,
            Instant pausedAt,
            Instant lastBackupAt,
            Instant createdAt,
            Instant updatedAt) {
        this(id, userId, assistantId, externalId, templateId, status, errorMessage,
                dekWrapped, envdTokenEnc, trafficTokenEnc,
                lastStartedAt, lastStartedAt, pausedAt, lastBackupAt, createdAt, updatedAt);
    }

    public BrowserSandbox {
        DomainPreconditions.requireNonNull(id, "id");
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        externalId = externalId == null ? "" : externalId.trim();
        templateId = templateId == null ? "" : templateId.trim();
        status = status == null ? BrowserStatus.COLD : status;
        errorMessage = errorMessage == null ? "" : errorMessage;
        dekWrapped = dekWrapped == null ? "" : dekWrapped;
        envdTokenEnc = envdTokenEnc == null ? "" : envdTokenEnc;
        trafficTokenEnc = trafficTokenEnc == null ? "" : trafficTokenEnc;
        DomainPreconditions.requireNonNull(createdAt, "createdAt");
        DomainPreconditions.requireNonNull(updatedAt, "updatedAt");
    }

    public static BrowserSandbox cold(UUID userId, UUID assistantId, String templateId, Instant now) {
        return new BrowserSandbox(
                UuidV7.next(),
                userId,
                assistantId,
                "",
                templateId == null ? "" : templateId,
                BrowserStatus.COLD,
                "",
                "",
                "",
                "",
                null,
                null,
                null,
                null,
                now,
                now);
    }
}
