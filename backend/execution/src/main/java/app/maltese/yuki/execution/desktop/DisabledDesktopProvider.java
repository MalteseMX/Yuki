package app.maltese.yuki.execution.desktop;

import app.maltese.yuki.domain.desktop.DesktopProvider;
import app.maltese.yuki.domain.desktop.DesktopSandbox;

import java.util.UUID;

/**
 * Placeholder {@link DesktopProvider} active when {@code yuki.desktop.enabled=false}.
 */
public final class DisabledDesktopProvider implements DesktopProvider {

    private static final String DISABLED_MSG = "Cloud desktop is disabled (yuki.desktop.enabled=false)";

    @Override
    public boolean isEnabled() {
        return false;
    }

    @Override
    public DesktopSandbox getStatus(UUID userId, UUID assistantId) {
        throw new UnsupportedOperationException(DISABLED_MSG);
    }

    @Override
    public StartResult startOrResume(UUID userId, UUID assistantId) {
        throw new UnsupportedOperationException(DISABLED_MSG);
    }

    @Override
    public DesktopSandbox pauseAndBackup(UUID userId, UUID assistantId) {
        throw new UnsupportedOperationException(DISABLED_MSG);
    }

    @Override
    public DesktopSandbox destroy(UUID userId, UUID assistantId) {
        throw new UnsupportedOperationException(DISABLED_MSG);
    }

    @Override
    public ExecResult execCommand(UUID userId, UUID assistantId, String command, int timeoutSeconds) {
        throw new UnsupportedOperationException(DISABLED_MSG);
    }

    @Override
    public byte[] captureScreenshot(UUID userId, UUID assistantId) {
        throw new UnsupportedOperationException(DISABLED_MSG);
    }

    @Override
    public SyncStats syncWorkspaceToDesktop(UUID userId, UUID assistantId) {
        throw new UnsupportedOperationException(DISABLED_MSG);
    }

    @Override
    public SyncStats syncDesktopToWorkspace(UUID userId, UUID assistantId) {
        throw new UnsupportedOperationException(DISABLED_MSG);
    }

    @Override
    public ViewerTicket issueViewerTicket(UUID userId, UUID assistantId) {
        throw new UnsupportedOperationException(DISABLED_MSG);
    }
}
