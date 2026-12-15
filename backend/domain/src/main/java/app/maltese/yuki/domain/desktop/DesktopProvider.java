package app.maltese.yuki.domain.desktop;

import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.time.Instant;
import java.util.UUID;

/**
 * Per-assistant cloud desktop control-plane provider port (decoupled from hot-path {@code desktop-gateway}).
 */
public interface DesktopProvider {

    record ViewerTicket(
            ViewerProtocol protocol,
            Instant expiresAt,
            String rfbWsUrl,
            String controlWsUrl,
            String vncPassword,
            long runtimeRemainingSec
    ) {
        public ViewerTicket {
            DomainPreconditions.requireNonNull(protocol, "protocol");
            DomainPreconditions.requireNonNull(expiresAt, "expiresAt");
            DomainPreconditions.requireNonBlank(rfbWsUrl, "rfbWsUrl");
            DomainPreconditions.requireNonBlank(controlWsUrl, "controlWsUrl");
            DomainPreconditions.requireNonBlank(vncPassword, "vncPassword");
            DomainPreconditions.requireNonNegative(runtimeRemainingSec, "runtimeRemainingSec");
        }
    }

    record StartResult(DesktopSandbox desktop, ViewerTicket viewer) {
        public StartResult {
            DomainPreconditions.requireNonNull(desktop, "desktop");
            DomainPreconditions.requireNonNull(viewer, "viewer");
        }
    }

    record ExecResult(int exitCode, String stdout, String stderr) {
        public ExecResult {
            stdout = stdout == null ? "" : stdout;
            stderr = stderr == null ? "" : stderr;
        }
    }

    record SyncStats(int uploaded, int downloaded, int skipped) {
    }

    boolean isEnabled();

    DesktopSandbox getStatus(UUID userId, UUID assistantId);

    StartResult startOrResume(UUID userId, UUID assistantId);

    DesktopSandbox pauseAndBackup(UUID userId, UUID assistantId);

    DesktopSandbox destroy(UUID userId, UUID assistantId);

    ExecResult execCommand(UUID userId, UUID assistantId, String command, int timeoutSeconds);

    byte[] captureScreenshot(UUID userId, UUID assistantId);

    SyncStats syncWorkspaceToDesktop(UUID userId, UUID assistantId);

    SyncStats syncDesktopToWorkspace(UUID userId, UUID assistantId);

    ViewerTicket issueViewerTicket(UUID userId, UUID assistantId);
}
