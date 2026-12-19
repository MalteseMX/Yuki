package app.maltese.yuki.api.browser;

import app.maltese.yuki.api.error.ApiException;
import app.maltese.yuki.api.error.ErrorCode;
import app.maltese.yuki.domain.assistant.AssistantRepository;
import app.maltese.yuki.domain.browser.BrowserProvider;
import app.maltese.yuki.domain.browser.BrowserSandbox;
import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.time.Instant;
import java.util.UUID;

/**
 * Control-plane service for per-assistant browser sandbox lifecycle and short-lived viewer ticket issuance.
 * Secret fields ({@code dekWrapped}, {@code envdTokenEnc}, {@code trafficTokenEnc}) are never serialized
 * to API responses.
 */
public final class BrowserControlService {

    public record BrowserSandboxView(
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
        public static BrowserSandboxView from(BrowserSandbox sandbox) {
            return new BrowserSandboxView(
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

    public record BrowserViewerView(
            String rfbWsUrl,
            String controlWsUrl,
            String vncPassword,
            Instant expiresAt,
            long runtimeRemainingSec
    ) {
        public static BrowserViewerView from(BrowserProvider.ViewerTicket ticket) {
            return new BrowserViewerView(
                    ticket.rfbWsUrl(),
                    ticket.controlWsUrl(),
                    ticket.vncPassword(),
                    ticket.expiresAt(),
                    ticket.runtimeRemainingSec());
        }
    }

    public record BrowserStartResultView(
            BrowserSandboxView browser,
            BrowserViewerView viewer
    ) {
    }

    private final AssistantRepository assistantRepository;
    private final BrowserProvider browserProvider;

    public BrowserControlService(
            AssistantRepository assistantRepository,
            BrowserProvider browserProvider) {
        this.assistantRepository = assistantRepository;
        this.browserProvider = DomainPreconditions.requireNonNull(browserProvider, "browserProvider");
    }

    public BrowserSandboxView getBrowser(UUID userId, UUID assistantId) {
        requireEnabled();
        requireOwnedAssistant(userId, assistantId);
        return BrowserSandboxView.from(browserProvider.getStatus(userId, assistantId));
    }

    public BrowserStartResultView startBrowser(UUID userId, UUID assistantId) {
        requireEnabled();
        requireOwnedAssistant(userId, assistantId);
        BrowserProvider.StartResult started = browserProvider.startOrResume(userId, assistantId);
        return new BrowserStartResultView(
                BrowserSandboxView.from(started.browser()),
                BrowserViewerView.from(started.viewer()));
    }

    public BrowserSandboxView pauseBrowser(UUID userId, UUID assistantId) {
        requireEnabled();
        requireOwnedAssistant(userId, assistantId);
        return BrowserSandboxView.from(browserProvider.pauseAndBackup(userId, assistantId));
    }

    public BrowserSandboxView destroyBrowser(UUID userId, UUID assistantId) {
        requireEnabled();
        requireOwnedAssistant(userId, assistantId);
        return BrowserSandboxView.from(browserProvider.destroy(userId, assistantId));
    }

    private void requireEnabled() {
        if (!browserProvider.isEnabled()) {
            throw new ApiException(ErrorCode.BROWSER_DISABLED, "Browser sandbox is currently disabled");
        }
    }

    private void requireOwnedAssistant(UUID userId, UUID assistantId) {
        if (assistantRepository != null && assistantRepository.findById(userId, assistantId).isEmpty()) {
            throw new ApiException(ErrorCode.NOT_FOUND, "Assistant not found");
        }
    }
}
