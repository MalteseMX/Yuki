package app.maltese.yuki.api.desktop;

import app.maltese.yuki.api.error.ApiException;
import app.maltese.yuki.api.error.ErrorCode;
import app.maltese.yuki.domain.assistant.AssistantRepository;
import app.maltese.yuki.domain.desktop.DesktopProvider;
import app.maltese.yuki.domain.desktop.DesktopSandbox;
import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.time.Instant;
import java.util.UUID;

/**
 * Control-plane service for per-assistant cloud desktop lifecycle and short-lived viewer ticket issuance.
 * Secret fields ({@code dekWrapped}, {@code envdTokenEnc}, {@code trafficTokenEnc}) are never serialized
 * to API responses.
 */
public final class DesktopControlService {

    public record DesktopSandboxView(
            UUID id,
            UUID userId,
            UUID assistantId,
            String externalId,
            String templateId,
            String status,
            String errorMessage,
            Instant lastStartedAt,
            Instant pausedAt,
            Instant lastBackupAt,
            Instant createdAt,
            Instant updatedAt
    ) {
        public static DesktopSandboxView from(DesktopSandbox sandbox) {
            return new DesktopSandboxView(
                    sandbox.id(),
                    sandbox.userId(),
                    sandbox.assistantId(),
                    sandbox.externalId(),
                    sandbox.templateId(),
                    sandbox.status().wireValue(),
                    sandbox.errorMessage(),
                    sandbox.lastStartedAt(),
                    sandbox.pausedAt(),
                    sandbox.lastBackupAt(),
                    sandbox.createdAt(),
                    sandbox.updatedAt());
        }
    }

    public record DesktopViewerView(
            String rfbWsUrl,
            String controlWsUrl,
            String vncPassword,
            Instant expiresAt,
            long runtimeRemainingSec
    ) {
        public static DesktopViewerView from(DesktopProvider.ViewerTicket ticket) {
            return new DesktopViewerView(
                    ticket.rfbWsUrl(),
                    ticket.controlWsUrl(),
                    ticket.vncPassword(),
                    ticket.expiresAt(),
                    ticket.runtimeRemainingSec());
        }
    }

    public record DesktopStartResultView(
            DesktopSandboxView desktop,
            DesktopViewerView viewer
    ) {
    }

    private final AssistantRepository assistantRepository;
    private final DesktopProvider desktopProvider;

    public DesktopControlService(
            AssistantRepository assistantRepository,
            DesktopProvider desktopProvider) {
        this.assistantRepository = assistantRepository;
        this.desktopProvider = DomainPreconditions.requireNonNull(desktopProvider, "desktopProvider");
    }

    public DesktopSandboxView getDesktop(UUID userId, UUID assistantId) {
        requireEnabled();
        requireOwnedAssistant(userId, assistantId);
        return DesktopSandboxView.from(desktopProvider.getStatus(userId, assistantId));
    }

    public DesktopStartResultView startDesktop(UUID userId, UUID assistantId) {
        requireEnabled();
        requireOwnedAssistant(userId, assistantId);
        DesktopProvider.StartResult started = desktopProvider.startOrResume(userId, assistantId);
        return new DesktopStartResultView(
                DesktopSandboxView.from(started.desktop()),
                DesktopViewerView.from(started.viewer()));
    }

    public DesktopSandboxView pauseDesktop(UUID userId, UUID assistantId) {
        requireEnabled();
        requireOwnedAssistant(userId, assistantId);
        return DesktopSandboxView.from(desktopProvider.pauseAndBackup(userId, assistantId));
    }

    public DesktopSandboxView destroyDesktop(UUID userId, UUID assistantId) {
        requireEnabled();
        requireOwnedAssistant(userId, assistantId);
        return DesktopSandboxView.from(desktopProvider.destroy(userId, assistantId));
    }

    private void requireEnabled() {
        if (!desktopProvider.isEnabled()) {
            throw new ApiException(ErrorCode.DESKTOP_DISABLED, "Cloud desktop is currently disabled");
        }
    }

    private void requireOwnedAssistant(UUID userId, UUID assistantId) {
        if (assistantRepository != null && assistantRepository.findById(userId, assistantId).isEmpty()) {
            throw new ApiException(ErrorCode.NOT_FOUND, "Assistant not found");
        }
    }
}
