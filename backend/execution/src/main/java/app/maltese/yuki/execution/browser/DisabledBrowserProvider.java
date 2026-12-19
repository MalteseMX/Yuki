package app.maltese.yuki.execution.browser;

import app.maltese.yuki.domain.browser.BrowserProvider;
import app.maltese.yuki.domain.browser.BrowserSandbox;

import java.util.List;
import java.util.UUID;

/**
 * Placeholder {@link BrowserProvider} active when {@code yuki.browser.enabled=false}.
 */
public final class DisabledBrowserProvider implements BrowserProvider {

    private static final String DISABLED_MSG = "Browser sandbox is disabled (yuki.browser.enabled=false)";

    @Override
    public boolean isEnabled() {
        return false;
    }

    @Override
    public BrowserSandbox getStatus(UUID userId, UUID assistantId) {
        throw new UnsupportedOperationException(DISABLED_MSG);
    }

    @Override
    public StartResult startOrResume(UUID userId, UUID assistantId) {
        throw new UnsupportedOperationException(DISABLED_MSG);
    }

    @Override
    public BrowserSandbox pauseAndBackup(UUID userId, UUID assistantId) {
        throw new UnsupportedOperationException(DISABLED_MSG);
    }

    @Override
    public BrowserSandbox destroy(UUID userId, UUID assistantId) {
        throw new UnsupportedOperationException(DISABLED_MSG);
    }

    @Override
    public ViewerTicket issueViewerTicket(UUID userId, UUID assistantId) {
        throw new UnsupportedOperationException(DISABLED_MSG);
    }

    @Override
    public List<BrowserTab> listTabs(UUID userId, UUID assistantId) {
        throw new UnsupportedOperationException(DISABLED_MSG);
    }

    @Override
    public NavigateResult navigate(UUID userId, UUID assistantId, NavigateRequest request) {
        throw new UnsupportedOperationException(DISABLED_MSG);
    }

    @Override
    public SnapshotResult snapshot(UUID userId, UUID assistantId, SnapshotOptions options) {
        throw new UnsupportedOperationException(DISABLED_MSG);
    }

    @Override
    public ActResult act(UUID userId, UUID assistantId, ActRequest request) {
        throw new UnsupportedOperationException(DISABLED_MSG);
    }

    @Override
    public EvalResult evalJs(UUID userId, UUID assistantId, String expression) {
        throw new UnsupportedOperationException(DISABLED_MSG);
    }

    @Override
    public ShellResult execShell(UUID userId, UUID assistantId, String command, String workdir, int timeoutSeconds) {
        throw new UnsupportedOperationException(DISABLED_MSG);
    }

    @Override
    public SyncStats syncWorkspaceToSandbox(UUID userId, UUID assistantId) {
        throw new UnsupportedOperationException(DISABLED_MSG);
    }

    @Override
    public SyncStats syncSandboxToWorkspace(UUID userId, UUID assistantId) {
        throw new UnsupportedOperationException(DISABLED_MSG);
    }
}
