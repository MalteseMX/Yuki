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
            boolean inViewport,
            int frameDepth,
            double x,
            double y,
            double width,
            double height
    ) {
        public BrowserElement(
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
                double height) {
            this(ref, role, tag, name, value, href, disabled, true, 0, x, y, width, height);
        }

        public BrowserElement {
            ref = ref == null ? "" : ref;
            role = role == null ? "" : role;
            tag = tag == null ? "" : tag;
            name = name == null ? "" : name;
            value = value == null ? "" : value;
            href = href == null ? "" : href;
        }
    }

    record BrowserViewport(int width, int height, int scrollX, int scrollY, int scrollHeight) {
    }

    record BrowserDialog(String type, String message, String defaultPrompt, String handled) {
        public BrowserDialog {
            type = type == null ? "" : type;
            message = message == null ? "" : message;
            defaultPrompt = defaultPrompt == null ? "" : defaultPrompt;
            handled = handled == null ? "" : handled;
        }
    }

    record BrowserDownload(String filename, String path, String state) {
        public BrowserDownload {
            filename = filename == null ? "" : filename;
            path = path == null ? "" : path;
            state = state == null ? "" : state;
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

    record SnapshotOptions(boolean includeScreenshot, String screenshotFormat, int maxElements, int maxTextChars) {
        public SnapshotOptions(boolean includeScreenshot, int maxElements, int maxTextChars) {
            this(includeScreenshot, "jpeg", maxElements, maxTextChars);
        }

        public SnapshotOptions {
            screenshotFormat = (screenshotFormat == null || screenshotFormat.isBlank()) ? "jpeg" : screenshotFormat.trim();
        }

        public static SnapshotOptions defaults() {
            return new SnapshotOptions(false, "jpeg", 80, 4000);
        }
    }

    record SnapshotResult(
            String targetId,
            String url,
            String title,
            List<BrowserElement> elements,
            String textSummary,
            BrowserViewport viewport,
            BrowserDialog lastDialog,
            List<String> consoleErrors,
            List<BrowserDownload> recentDownloads,
            String screenshotBase64,
            String screenshotMimeType
    ) {
        public SnapshotResult(
                String targetId,
                String url,
                String title,
                List<BrowserElement> elements,
                String textSummary,
                String screenshotBase64) {
            this(targetId, url, title, elements, textSummary, null, null, List.of(), List.of(), screenshotBase64, "image/png");
        }

        public SnapshotResult {
            targetId = targetId == null ? "" : targetId;
            url = url == null ? "" : url;
            title = title == null ? "" : title;
            elements = elements == null ? List.of() : List.copyOf(elements);
            textSummary = textSummary == null ? "" : textSummary;
            consoleErrors = consoleErrors == null ? List.of() : List.copyOf(consoleErrors);
            recentDownloads = recentDownloads == null ? List.of() : List.copyOf(recentDownloads);
            screenshotBase64 = screenshotBase64 == null ? "" : screenshotBase64;
            screenshotMimeType = (screenshotMimeType == null || screenshotMimeType.isBlank())
                    ? "image/jpeg"
                    : screenshotMimeType;
        }
    }

    record ActRequest(
            String action,
            String ref,
            String selector,
            String targetRef,
            String text,
            String key,
            String value,
            String filePath,
            Double x,
            Double y,
            Double toX,
            Double toY,
            int deltaX,
            int deltaY,
            int waitMs,
            Boolean accept,
            String promptText
    ) {
        public ActRequest(
                String action,
                String ref,
                String selector,
                String text,
                String key,
                String value,
                int deltaY,
                int waitMs) {
            this(action, ref, selector, "", text, key, value, "", null, null, null, null, 0, deltaY, waitMs, null, "");
        }

        public ActRequest {
            DomainPreconditions.requireNonBlank(action, "action");
            ref = ref == null ? "" : ref;
            selector = selector == null ? "" : selector;
            targetRef = targetRef == null ? "" : targetRef;
            text = text == null ? "" : text;
            key = key == null ? "" : key;
            value = value == null ? "" : value;
            filePath = filePath == null ? "" : filePath;
            promptText = promptText == null ? "" : promptText;
        }
    }

    record ActResult(
            boolean ok,
            String url,
            String title,
            String message,
            List<BrowserTab> newTabs,
            BrowserDialog lastDialog,
            List<BrowserDownload> recentDownloads
    ) {
        public ActResult(boolean ok, String url, String title, String message) {
            this(ok, url, title, message, List.of(), null, List.of());
        }

        public ActResult {
            url = url == null ? "" : url;
            title = title == null ? "" : title;
            message = message == null ? "" : message;
            newTabs = newTabs == null ? List.of() : List.copyOf(newTabs);
            recentDownloads = recentDownloads == null ? List.of() : List.copyOf(recentDownloads);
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
