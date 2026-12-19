package app.maltese.yuki.domain.browser;

import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Per-assistant browser-only sandbox control-plane provider port.
 *
 * <p>Exposes ONLY Chromium browser automation (via daemon CDP endpoints),
 * live browser viewer tickets (decoupled from hot-path {@code browser-gateway}),
 * workspace-scoped shell execution for data processing, and workspace file sync.
 */
public interface BrowserProvider {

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

    record StartResult(BrowserSandbox browser, ViewerTicket viewer) {
        public StartResult {
            DomainPreconditions.requireNonNull(browser, "browser");
            DomainPreconditions.requireNonNull(viewer, "viewer");
        }
    }

    record BrowserTab(String targetId, String title, String url, boolean active) {
        public BrowserTab {
            targetId = targetId == null ? "" : targetId;
            title = title == null ? "" : title;
            url = url == null ? "" : url;
        }
    }

    record BrowserElement(
            String ref,
            String role,
            String tag,
            String name,
            String value,
            String href,
            boolean disabled,
            double x,
            double y,
            double width,
            double height
    ) {
        public BrowserElement {
            ref = ref == null ? "" : ref;
            role = role == null ? "" : role;
            tag = tag == null ? "" : tag;
            name = name == null ? "" : name;
            value = value == null ? "" : value;
            href = href == null ? "" : href;
        }
    }

    record NavigateRequest(String action, String url, String targetId) {
        public NavigateRequest {
            DomainPreconditions.requireNonBlank(action, "action");
            url = url == null ? "" : url;
            targetId = targetId == null ? "" : targetId;
        }
    }

    record NavigateResult(boolean ok, String targetId, String url, String title, List<BrowserTab> tabs) {
        public NavigateResult {
            targetId = targetId == null ? "" : targetId;
            url = url == null ? "" : url;
            title = title == null ? "" : title;
            tabs = tabs == null ? List.of() : List.copyOf(tabs);
        }
    }

    record SnapshotOptions(boolean includeScreenshot, int maxElements, int maxTextChars) {
        public static SnapshotOptions defaults() {
            return new SnapshotOptions(false, 80, 4000);
        }
    }

    record SnapshotResult(
            String targetId,
            String url,
            String title,
            List<BrowserElement> elements,
            String textSummary,
            String screenshotBase64
    ) {
        public SnapshotResult {
            targetId = targetId == null ? "" : targetId;
            url = url == null ? "" : url;
            title = title == null ? "" : title;
            elements = elements == null ? List.of() : List.copyOf(elements);
            textSummary = textSummary == null ? "" : textSummary;
            screenshotBase64 = screenshotBase64 == null ? "" : screenshotBase64;
        }
    }

    record ActRequest(
            String action,
            String ref,
            String selector,
            String text,
            String key,
            String value,
            int deltaY,
            int waitMs
    ) {
        public ActRequest {
            DomainPreconditions.requireNonBlank(action, "action");
            ref = ref == null ? "" : ref;
            selector = selector == null ? "" : selector;
            text = text == null ? "" : text;
            key = key == null ? "" : key;
            value = value == null ? "" : value;
        }
    }

    record ActResult(boolean ok, String url, String title, String message) {
        public ActResult {
            url = url == null ? "" : url;
            title = title == null ? "" : title;
            message = message == null ? "" : message;
        }
    }

    record EvalResult(boolean ok, String resultJson, String error) {
        public EvalResult {
            resultJson = resultJson == null ? "" : resultJson;
            error = error == null ? "" : error;
        }
    }

    record ShellResult(int exitCode, String stdout, String stderr) {
        public ShellResult {
            stdout = stdout == null ? "" : stdout;
            stderr = stderr == null ? "" : stderr;
        }
    }

    record SyncStats(int uploaded, int downloaded, int skipped) {
    }

    boolean isEnabled();

    BrowserSandbox getStatus(UUID userId, UUID assistantId);

    StartResult startOrResume(UUID userId, UUID assistantId);

    BrowserSandbox pauseAndBackup(UUID userId, UUID assistantId);

    BrowserSandbox destroy(UUID userId, UUID assistantId);

    ViewerTicket issueViewerTicket(UUID userId, UUID assistantId);

    List<BrowserTab> listTabs(UUID userId, UUID assistantId);

    NavigateResult navigate(UUID userId, UUID assistantId, NavigateRequest request);

    SnapshotResult snapshot(UUID userId, UUID assistantId, SnapshotOptions options);

    ActResult act(UUID userId, UUID assistantId, ActRequest request);

    EvalResult evalJs(UUID userId, UUID assistantId, String expression);

    ShellResult execShell(UUID userId, UUID assistantId, String command, String workdir, int timeoutSeconds);

    SyncStats syncWorkspaceToSandbox(UUID userId, UUID assistantId);

    SyncStats syncSandboxToWorkspace(UUID userId, UUID assistantId);
}
