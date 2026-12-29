package app.maltese.yuki.execution.browser;

import app.maltese.yuki.common.crypto.Hashing;
import app.maltese.yuki.common.id.UuidV7;
import app.maltese.yuki.domain.agent.WsEventPublisher;
import app.maltese.yuki.domain.agent.WsEventType;
import app.maltese.yuki.domain.assistant.AssistantMessage;
import app.maltese.yuki.domain.assistant.AssistantRepository;
import app.maltese.yuki.domain.assistant.MessageRole;
import app.maltese.yuki.domain.assistant.MessageSenderType;
import app.maltese.yuki.domain.assistant.NewAssistantMessage;
import app.maltese.yuki.domain.browser.BrowserLockPort;
import app.maltese.yuki.domain.browser.BrowserProvider;
import app.maltese.yuki.domain.browser.BrowserTakeover;
import app.maltese.yuki.domain.browser.BrowserTakeoverRepository;
import app.maltese.yuki.domain.browser.NewBrowserTakeover;
import app.maltese.yuki.domain.media.EphemeralMediaStore;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.RawJson;
import app.maltese.yuki.domain.tool.InspectMediaRef;
import app.maltese.yuki.domain.tool.PendingApprovalInfo;
import app.maltese.yuki.domain.tool.ProgramAccess;
import app.maltese.yuki.domain.tool.RiskLevel;
import app.maltese.yuki.domain.tool.ToolExecContext;
import app.maltese.yuki.domain.tool.ToolHandler;
import app.maltese.yuki.domain.tool.ToolResult;
import app.maltese.yuki.domain.tool.ToolRisk;
import app.maltese.yuki.domain.tool.ToolSpec;
import app.maltese.yuki.domain.workspace.WorkspaceFileSystem;
import app.maltese.yuki.domain.workspace.WorkspaceNode;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Built-in browser-only sandbox and data-processing shell tools registered in {@code execution}
 * when {@code yuki.browser.enabled=true}.
 */
public final class BrowserTools {

    public static final String REQUEST_TAKEOVER_TOOL = "browser_request_takeover";

    private BrowserTools() {
    }

    public static List<ToolSpec> allSpecs() {
        return List.of(
                BrowserOpenTool.SPEC,
                BrowserNavigateTool.SPEC,
                BrowserSnapshotTool.SPEC,
                BrowserActTool.SPEC,
                BrowserEvalTool.SPEC,
                BrowserRequestTakeoverTool.SPEC,
                SandboxShellTool.SPEC,
                SandboxSyncTool.SPEC);
    }

    public static List<ToolHandler> createAll(
            BrowserProvider browserProvider,
            WorkspaceFileSystem workspaceFileSystem,
            ObjectMapper mapper) {
        return createAll(browserProvider, workspaceFileSystem, null, null, null, null, null, mapper);
    }

    public static List<ToolHandler> createAll(
            BrowserProvider browserProvider,
            WorkspaceFileSystem workspaceFileSystem,
            EphemeralMediaStore ephemeralMediaStore,
            BrowserTakeoverRepository takeoverRepository,
            BrowserLockPort lockPort,
            AssistantRepository assistantRepository,
            WsEventPublisher wsPublisher,
            ObjectMapper mapper) {
        DomainPreconditions.requireNonNull(browserProvider, "browserProvider");
        ObjectMapper om = mapper == null ? new ObjectMapper() : mapper;
        return List.of(
                new BrowserOpenTool(browserProvider, om),
                new BrowserNavigateTool(browserProvider, om),
                new BrowserSnapshotTool(browserProvider, workspaceFileSystem, ephemeralMediaStore, om),
                new BrowserActTool(browserProvider, om),
                new BrowserEvalTool(browserProvider, om),
                new BrowserRequestTakeoverTool(
                        browserProvider, takeoverRepository, lockPort, assistantRepository, wsPublisher, om),
                new SandboxShellTool(browserProvider, om),
                new SandboxSyncTool(browserProvider, om));
    }

    static final class BrowserOpenTool implements ToolHandler {
        private static final ToolSpec SPEC = new ToolSpec(
                "browser_open",
                "Start or resume the assistant's browser sandbox so the user can view or interact with Chromium live.",
                new RawJson("""
                        {
                          "type": "object",
                          "properties": {
                            "label": {"type": "string", "description": "Optional short label shown on the chat browser entry chip."}
                          }
                        }
                        """),
                ToolRisk.SAFE,
                ProgramAccess.NONE);

        private final BrowserProvider provider;
        private final ObjectMapper mapper;

        BrowserOpenTool(BrowserProvider provider, ObjectMapper mapper) {
            this.provider = provider;
            this.mapper = mapper;
        }

        @Override
        public ToolSpec spec() {
            return SPEC;
        }

        @Override
        public ToolResult execute(ToolExecContext context, String argumentsJson) {
            JsonNode args = parse(mapper, argumentsJson);
            String label = textOrDefault(args, "label", "打开浏览器");
            BrowserProvider.StartResult started = provider.startOrResume(context.userId(), context.assistantId());
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("status", started.browser().status().wireValue());
            out.put("externalId", started.browser().externalId());
            out.put("runtimeRemainingSec", started.viewer().runtimeRemainingSec());
            out.put("browserEntry", Map.of(
                    "type", "browser_entry",
                    "assistantId", context.assistantId().toString(),
                    "label", label));
            return ToolResult.ok(mapper.writeValueAsString(out));
        }
    }

    static final class BrowserNavigateTool implements ToolHandler {
        private static final ToolSpec SPEC = new ToolSpec(
                "browser_navigate",
                "Navigate or manage tabs in the assistant's Chromium browser via CDP (goto, back, forward, reload, new_tab, switch_tab, close_tab, list_tabs).",
                new RawJson("""
                        {
                          "type": "object",
                          "properties": {
                            "action": {
                              "type": "string",
                              "enum": ["goto", "back", "forward", "reload", "new_tab", "switch_tab", "close_tab", "list_tabs"],
                              "description": "Navigation or tab action."
                            },
                            "url": {"type": "string", "description": "Target HTTP(S) URL for goto or new_tab."},
                            "targetId": {"type": "string", "description": "Tab targetId for switch_tab or close_tab."}
                          },
                          "required": ["action"]
                        }
                        """),
                ToolRisk.SAFE,
                ProgramAccess.READ);

        private final BrowserProvider provider;
        private final ObjectMapper mapper;

        BrowserNavigateTool(BrowserProvider provider, ObjectMapper mapper) {
            this.provider = provider;
            this.mapper = mapper;
        }

        @Override
        public ToolSpec spec() {
            return SPEC;
        }

        @Override
        public ToolResult execute(ToolExecContext context, String argumentsJson) {
            JsonNode args = parse(mapper, argumentsJson);
            String action = textOrDefault(args, "action", "").toLowerCase();
            if (action.isBlank()) {
                return ToolResult.failed("action must not be blank");
            }
            if ("list_tabs".equals(action)) {
                List<BrowserProvider.BrowserTab> tabs = provider.listTabs(context.userId(), context.assistantId());
                return ToolResult.ok(mapper.writeValueAsString(Map.of("ok", true, "tabs", tabs)));
            }
            String url = textOrDefault(args, "url", "");
            String targetId = textOrDefault(args, "targetId", "");
            BrowserProvider.NavigateResult res = provider.navigate(
                    context.userId(),
                    context.assistantId(),
                    new BrowserProvider.NavigateRequest(action, url, targetId));
            return ToolResult.ok(mapper.writeValueAsString(res));
        }
    }

    static final class BrowserSnapshotTool implements ToolHandler {
        private static final ToolSpec SPEC = new ToolSpec(
                "browser_snapshot",
                "Inspect the active Chromium tab via CDP: returns interactive elements (traversing Shadow DOM and same-origin iframes) with refs (e1, e2, ...) for browser_act, viewport/dialog/download diagnostics, untrusted page text, and optional inline visual screenshot.",
                new RawJson("""
                        {
                          "type": "object",
                          "properties": {
                            "includeScreenshot": {"type": "boolean", "description": "Attach a visual screenshot directly for multimodal inspection (default false)."},
                            "filename": {"type": "string", "description": "Optional filename to also persist the screenshot under workspace .screenshots/."},
                            "maxElements": {"type": "integer", "description": "Max interactive elements to return (default 80, max 200)."},
                            "maxTextChars": {"type": "integer", "description": "Max visible text summary characters (default 4000, max 20000)."}
                          }
                        }
                        """),
                ToolRisk.SAFE,
                ProgramAccess.READ);

        private final BrowserProvider provider;
        private final WorkspaceFileSystem workspaceFileSystem;
        private final EphemeralMediaStore ephemeralMediaStore;
        private final ObjectMapper mapper;

        BrowserSnapshotTool(
                BrowserProvider provider,
                WorkspaceFileSystem workspaceFileSystem,
                EphemeralMediaStore ephemeralMediaStore,
                ObjectMapper mapper) {
            this.provider = provider;
            this.workspaceFileSystem = workspaceFileSystem;
            this.ephemeralMediaStore = ephemeralMediaStore;
            this.mapper = mapper;
        }

        @Override
        public ToolSpec spec() {
            return SPEC;
        }

        @Override
        public ToolResult execute(ToolExecContext context, String argumentsJson) {
            JsonNode args = parse(mapper, argumentsJson);
            boolean includeScreenshot = args.has("includeScreenshot") && args.get("includeScreenshot").asBoolean(false);
            String requestedFilename = textOrDefault(args, "filename", "");
            boolean wantPng = requestedFilename.toLowerCase().endsWith(".png");
            int maxElements = args.has("maxElements") && args.get("maxElements").isNumber()
                    ? Math.max(10, Math.min(200, args.get("maxElements").asInt()))
                    : 80;
            int maxTextChars = args.has("maxTextChars") && args.get("maxTextChars").isNumber()
                    ? Math.max(500, Math.min(20_000, args.get("maxTextChars").asInt()))
                    : 4000;

            BrowserProvider.SnapshotResult snap = provider.snapshot(
                    context.userId(),
                    context.assistantId(),
                    new BrowserProvider.SnapshotOptions(
                            includeScreenshot,
                            wantPng ? "png" : "jpeg",
                            maxElements,
                            maxTextChars));

            Map<String, Object> out = new LinkedHashMap<>();
            out.put("targetId", snap.targetId());
            out.put("url", snap.url());
            out.put("title", snap.title());
            if (snap.viewport() != null) {
                out.put("viewport", snap.viewport());
            }
            if (snap.lastDialog() != null) {
                out.put("lastDialog", snap.lastDialog());
            }
            if (!snap.consoleErrors().isEmpty()) {
                out.put("consoleErrors", snap.consoleErrors());
            }
            if (!snap.recentDownloads().isEmpty()) {
                out.put("recentDownloads", snap.recentDownloads());
            }
            out.put("elements", snap.elements());
            out.put("textSummary", wrapUntrustedWebContent(snap.url(), snap.textSummary()));

            List<InspectMediaRef> mediaRefs = List.of();
            if (includeScreenshot && !snap.screenshotBase64().isBlank()) {
                byte[] imgBytes = Base64.getDecoder().decode(snap.screenshotBase64());
                String mimeType = snap.screenshotMimeType();
                String ext = "image/png".equalsIgnoreCase(mimeType) ? ".png" : ".jpg";
                String displayName = requestedFilename.isBlank()
                        ? "browser-" + Instant.now().toEpochMilli() + ext
                        : requestedFilename;
                out.put("screenshotSizeBytes", imgBytes.length);
                out.put("screenshotMimeType", mimeType);

                if (ephemeralMediaStore != null && imgBytes.length > 0 && imgBytes.length <= EphemeralMediaStore.MAX_BYTES) {
                    UUID mediaId = ephemeralMediaStore.store(context.userId(), mimeType, displayName, imgBytes);
                    out.put("screenshotAttached", true);
                    out.put("screenshotMediaId", mediaId.toString());
                    mediaRefs = List.of(InspectMediaRef.of(mediaId, mimeType, displayName));
                }

                // Persist into workspace .screenshots/ only when caller explicitly requests a filename.
                if (workspaceFileSystem != null && !requestedFilename.isBlank()) {
                    String safeName = requestedFilename.replaceAll("[^a-zA-Z0-9._-]", "_");
                    if (!safeName.toLowerCase().endsWith(".png") && !safeName.toLowerCase().endsWith(".jpg")
                            && !safeName.toLowerCase().endsWith(".jpeg")) {
                        safeName = safeName + ext;
                    }
                    WorkspaceNode saved = workspaceFileSystem.writeBinaryFile(
                            context.userId(), context.assistantId(), ".screenshots/" + safeName, imgBytes, mimeType, null);
                    out.put("screenshotWorkspacePath", saved.path());
                    out.put("screenshotEtag", saved.etag());
                }
            }
            String json = mapper.writeValueAsString(out);
            return mediaRefs.isEmpty() ? ToolResult.ok(json) : ToolResult.okWithMedia(json, mediaRefs);
        }

        private static String wrapUntrustedWebContent(String url, String text) {
            if (text == null || text.isBlank()) {
                return "";
            }
            String safeOrigin = BrowserAuditRecorder.sanitizeUrl(url).replace("\"", "");
            return "<untrusted_web_content origin=\"" + safeOrigin + "\">\n"
                    + text + "\n</untrusted_web_content>";
        }
    }

    static final class BrowserActTool implements ToolHandler {
        private static final ToolSpec SPEC = new ToolSpec(
                "browser_act",
                "Interact with the active Chromium tab via CDP (click, double_click, right_click, click_at, drag, type, fill, press, select, scroll, hover, upload_file, wait, wait_for, handle_dialog). Prefer element ref from browser_snapshot.",
                new RawJson("""
                        {
                          "type": "object",
                          "properties": {
                            "action": {
                              "type": "string",
                              "enum": ["click", "double_click", "right_click", "click_at", "drag", "type", "fill", "press", "select", "scroll", "hover", "upload_file", "wait", "wait_for", "handle_dialog"],
                              "description": "Interaction action."
                            },
                            "ref": {"type": "string", "description": "Element ref from browser_snapshot (e.g. e1)."},
                            "selector": {"type": "string", "description": "Fallback CSS selector if ref is not provided (or selector to wait for)."},
                            "targetRef": {"type": "string", "description": "Destination element ref for drag."},
                            "text": {"type": "string", "description": "Text to type/fill or substring to wait_for."},
                            "key": {"type": "string", "description": "Key or modifier combo for press (e.g. Enter, ArrowDown, Control+a)."},
                            "value": {"type": "string", "description": "Option value or label for select."},
                            "filePath": {"type": "string", "description": "Relative path inside /workspace for upload_file."},
                            "x": {"type": "number", "description": "Viewport X coordinate for click_at or drag start."},
                            "y": {"type": "number", "description": "Viewport Y coordinate for click_at or drag start."},
                            "toX": {"type": "number", "description": "Destination viewport X for drag."},
                            "toY": {"type": "number", "description": "Destination viewport Y for drag."},
                            "deltaX": {"type": "integer", "description": "Horizontal scroll pixels."},
                            "deltaY": {"type": "integer", "description": "Vertical scroll pixels (positive scrolls down)."},
                            "waitMs": {"type": "integer", "description": "Milliseconds to wait or wait_for timeout (max 15000)."},
                            "accept": {"type": "boolean", "description": "Accept or dismiss for handle_dialog."},
                            "promptText": {"type": "string", "description": "Prompt text for handle_dialog."}
                          },
                          "required": ["action"]
                        }
                        """),
                ToolRisk.SAFE,
                ProgramAccess.WRITE);

        private final BrowserProvider provider;
        private final ObjectMapper mapper;

        BrowserActTool(BrowserProvider provider, ObjectMapper mapper) {
            this.provider = provider;
            this.mapper = mapper;
        }

        @Override
        public ToolSpec spec() {
            return SPEC;
        }

        @Override
        public ToolResult execute(ToolExecContext context, String argumentsJson) {
            JsonNode args = parse(mapper, argumentsJson);
            String action = textOrDefault(args, "action", "").toLowerCase();
            if (action.isBlank()) {
                return ToolResult.failed("action must not be blank");
            }
            BrowserProvider.ActRequest req = new BrowserProvider.ActRequest(
                    action,
                    textOrDefault(args, "ref", ""),
                    textOrDefault(args, "selector", ""),
                    textOrDefault(args, "targetRef", ""),
                    rawText(args, "text"),
                    textOrDefault(args, "key", ""),
                    rawText(args, "value"),
                    textOrDefault(args, "filePath", ""),
                    nullableDouble(args, "x"),
                    nullableDouble(args, "y"),
                    nullableDouble(args, "toX"),
                    nullableDouble(args, "toY"),
                    args.has("deltaX") && args.get("deltaX").isNumber() ? args.get("deltaX").asInt() : 0,
                    args.has("deltaY") && args.get("deltaY").isNumber() ? args.get("deltaY").asInt() : 0,
                    args.has("waitMs") && args.get("waitMs").isNumber() ? args.get("waitMs").asInt() : 0,
                    args.has("accept") && args.get("accept").isBoolean() ? args.get("accept").asBoolean() : null,
                    rawText(args, "promptText"));
            BrowserProvider.ActResult res = provider.act(context.userId(), context.assistantId(), req);
            return ToolResult.ok(mapper.writeValueAsString(res));
        }
    }

    static final class BrowserEvalTool implements ToolHandler {
        private static final ToolSpec SPEC = new ToolSpec(
                "browser_eval",
                "Evaluate a JavaScript expression inside the active Chromium page via CDP Runtime.evaluate and return its JSON result.",
                new RawJson("""
                        {
                          "type": "object",
                          "properties": {
                            "expression": {"type": "string", "description": "JavaScript expression to evaluate in page context."}
                          },
                          "required": ["expression"]
                        }
                        """),
                ToolRisk.REVIEW_REQUIRED,
                ProgramAccess.WRITE);

        private final BrowserProvider provider;
        private final ObjectMapper mapper;

        BrowserEvalTool(BrowserProvider provider, ObjectMapper mapper) {
            this.provider = provider;
            this.mapper = mapper;
        }

        @Override
        public ToolSpec spec() {
            return SPEC;
        }

        @Override
        public ToolResult execute(ToolExecContext context, String argumentsJson) {
            JsonNode args = parse(mapper, argumentsJson);
            String expression = rawText(args, "expression");
            if (expression.isBlank()) {
                return ToolResult.failed("expression must not be blank");
            }
            BrowserProvider.EvalResult res = provider.evalJs(context.userId(), context.assistantId(), expression);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("ok", res.ok());
            if (!res.resultJson().isBlank()) {
                out.put("result", mapper.readTree(res.resultJson()));
            }
            if (!res.error().isBlank()) {
                out.put("error", res.error());
            }
            return ToolResult.ok(mapper.writeValueAsString(out));
        }
    }

    static final class BrowserRequestTakeoverTool implements ToolHandler {
        private static final Duration TAKEOVER_TTL = Duration.ofMinutes(10);

        private static final ToolSpec SPEC = new ToolSpec(
                REQUEST_TAKEOVER_TOOL,
                "Pause execution and hand the live browser over to the user when human interaction is required (CAPTCHA/anti-bot verification, login/QR scan, 2FA, payment, or sensitive confirmation). Never attempt to bypass CAPTCHAs yourself.",
                new RawJson("""
                        {
                          "type": "object",
                          "properties": {
                            "reason": {"type": "string", "description": "Concise human-readable reason why the user needs to take over the browser."},
                            "instructions": {"type": "string", "description": "Optional brief guidance on what to complete before handing control back."}
                          },
                          "required": ["reason"]
                        }
                        """),
                ToolRisk.SAFE,
                ProgramAccess.NONE);

        private final BrowserProvider provider;
        private final BrowserTakeoverRepository takeoverRepository;
        private final BrowserLockPort lockPort;
        private final AssistantRepository assistantRepository;
        private final WsEventPublisher wsPublisher;
        private final ObjectMapper mapper;

        BrowserRequestTakeoverTool(
                BrowserProvider provider,
                BrowserTakeoverRepository takeoverRepository,
                BrowserLockPort lockPort,
                AssistantRepository assistantRepository,
                WsEventPublisher wsPublisher,
                ObjectMapper mapper) {
            this.provider = provider;
            this.takeoverRepository = takeoverRepository;
            this.lockPort = lockPort;
            this.assistantRepository = assistantRepository;
            this.wsPublisher = wsPublisher == null ? WsEventPublisher.noop() : wsPublisher;
            this.mapper = mapper;
        }

        @Override
        public ToolSpec spec() {
            return SPEC;
        }

        @Override
        public ToolResult execute(ToolExecContext context, String argumentsJson) {
            if (context.isSubAgent()) {
                return ToolResult.failed("Sub-agent cannot request user browser takeover directly; report back to the main assistant.");
            }
            JsonNode args = parse(mapper, argumentsJson);
            String reason = textOrDefault(args, "reason", "需要你接管浏览器完成验证或登录");
            String instructions = textOrDefault(args, "instructions", "打开浏览器完成操作后，点击「我已完成，继续」交还助手。");

            // Ensure browser sandbox is awake so user can open it immediately.
            provider.startOrResume(context.userId(), context.assistantId());

            UUID takeoverId = UuidV7.next();
            Instant expiresAt = Instant.now().plus(TAKEOVER_TTL);
            if (takeoverRepository != null) {
                BrowserTakeover created = takeoverRepository.create(new NewBrowserTakeover(
                        takeoverId,
                        context.userId(),
                        context.assistantId(),
                        context.runId(),
                        context.toolCallId(),
                        reason,
                        instructions,
                        expiresAt));
                takeoverId = created.id();
            }
            if (lockPort != null) {
                lockPort.setTakeoverLock(context.assistantId(), takeoverId, TAKEOVER_TTL);
            }

            if (assistantRepository != null) {
                Map<String, Object> cardPart = new LinkedHashMap<>();
                cardPart.put("type", "browser_takeover");
                cardPart.put("takeoverId", takeoverId.toString());
                cardPart.put("assistantId", context.assistantId().toString());
                cardPart.put("runId", context.runId().toString());
                cardPart.put("reason", reason);
                cardPart.put("instructions", instructions);
                cardPart.put("status", "pending");
                cardPart.put("expiresAt", expiresAt.toString());

                List<Map<String, Object>> parts = List.of(cardPart);
                AssistantMessage msg = assistantRepository.appendMessage(new NewAssistantMessage(
                        context.userId(),
                        context.assistantId(),
                        null,
                        MessageRole.ASSISTANT,
                        MessageSenderType.SYSTEM,
                        context.runId(),
                        context.toolCallId(),
                        reason,
                        new RawJson(mapper.writeValueAsString(parts)),
                        null));

                Map<String, Object> msgData = new LinkedHashMap<>();
                msgData.put("id", msg.id().toString());
                msgData.put("assistantId", msg.assistantId().toString());
                msgData.put("seq", msg.seq());
                msgData.put("role", msg.role().wireValue());
                msgData.put("senderType", msg.senderType().wireValue());
                msgData.put("contentText", msg.contentText());
                msgData.put("parts", parts);
                msgData.put("createdAt", msg.createdAt().toString());
                wsPublisher.publishToUser(context.userId(), context.assistantId(),
                        WsEventType.MESSAGE_CREATED, mapper.writeValueAsString(msgData));
            }

            String safeArgs = (argumentsJson == null || argumentsJson.isBlank()) ? "{}" : argumentsJson;
            return ToolResult.awaitingApproval(new PendingApprovalInfo(
                    takeoverId,
                    context.toolCallId(),
                    REQUEST_TAKEOVER_TOOL,
                    safeArgs,
                    Hashing.sha256Hex(safeArgs),
                    RiskLevel.MEDIUM,
                    reason,
                    instructions,
                    expiresAt));
        }
    }

    static final class SandboxShellTool implements ToolHandler {
        private static final ToolSpec SPEC = new ToolSpec(
                "sandbox_shell",
                "Run a shell command inside /workspace of the isolated sandbox for data processing (python3, jq, awk, sed, curl, CSV/JSON/text transforms). Do not use this to launch GUI desktop apps.",
                new RawJson("""
                        {
                          "type": "object",
                          "properties": {
                            "command": {"type": "string", "description": "Shell command to execute under /workspace."},
                            "workdir": {"type": "string", "description": "Optional relative subdirectory under /workspace."},
                            "timeoutSeconds": {"type": "integer", "description": "Optional timeout in seconds (5..300, default 60)."}
                          },
                          "required": ["command"]
                        }
                        """),
                ToolRisk.REVIEW_REQUIRED,
                ProgramAccess.WRITE);

        private final BrowserProvider provider;
        private final ObjectMapper mapper;

        SandboxShellTool(BrowserProvider provider, ObjectMapper mapper) {
            this.provider = provider;
            this.mapper = mapper;
        }

        @Override
        public ToolSpec spec() {
            return SPEC;
        }

        @Override
        public ToolResult execute(ToolExecContext context, String argumentsJson) {
            JsonNode args = parse(mapper, argumentsJson);
            String command = rawText(args, "command");
            if (command.isBlank()) {
                return ToolResult.failed("command must not be blank");
            }
            String workdir = textOrDefault(args, "workdir", "");
            int timeout = args.has("timeoutSeconds") && args.get("timeoutSeconds").isNumber()
                    ? Math.max(5, Math.min(300, args.get("timeoutSeconds").asInt()))
                    : 60;
            BrowserProvider.ShellResult result = provider.execShell(
                    context.userId(), context.assistantId(), command, workdir, timeout);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("exitCode", result.exitCode());
            out.put("stdout", truncate(result.stdout(), 16_000));
            out.put("stderr", truncate(result.stderr(), 8_000));
            return ToolResult.ok(mapper.writeValueAsString(out));
        }
    }

    static final class SandboxSyncTool implements ToolHandler {
        private static final ToolSpec SPEC = new ToolSpec(
                "sandbox_sync",
                "Synchronize files between the assistant's persistent workspace and /workspace inside the sandbox.",
                new RawJson("""
                        {
                          "type": "object",
                          "properties": {
                            "direction": {
                              "type": "string",
                              "enum": ["to_sandbox", "to_workspace", "both"],
                              "description": "Sync direction (default both)."
                            }
                          }
                        }
                        """),
                ToolRisk.SAFE,
                ProgramAccess.WRITE);

        private final BrowserProvider provider;
        private final ObjectMapper mapper;

        SandboxSyncTool(BrowserProvider provider, ObjectMapper mapper) {
            this.provider = provider;
            this.mapper = mapper;
        }

        @Override
        public ToolSpec spec() {
            return SPEC;
        }

        @Override
        public ToolResult execute(ToolExecContext context, String argumentsJson) {
            JsonNode args = parse(mapper, argumentsJson);
            String dir = textOrDefault(args, "direction", "both").toLowerCase();
            int uploaded = 0;
            int downloaded = 0;
            int skipped = 0;
            if ("to_sandbox".equals(dir) || "both".equals(dir)) {
                BrowserProvider.SyncStats s = provider.syncWorkspaceToSandbox(context.userId(), context.assistantId());
                uploaded += s.uploaded();
                skipped += s.skipped();
            }
            if ("to_workspace".equals(dir) || "both".equals(dir)) {
                BrowserProvider.SyncStats s = provider.syncSandboxToWorkspace(context.userId(), context.assistantId());
                downloaded += s.downloaded();
                skipped += s.skipped();
            }
            return ToolResult.ok(mapper.writeValueAsString(Map.of(
                    "direction", dir,
                    "uploaded", uploaded,
                    "downloaded", downloaded,
                    "skipped", skipped)));
        }
    }

    private static JsonNode parse(ObjectMapper mapper, String raw) {
        if (raw == null || raw.isBlank()) {
            return mapper.createObjectNode();
        }
        return mapper.readTree(raw);
    }

    private static String textOrDefault(JsonNode node, String field, String fallback) {
        if (node == null || !node.has(field) || node.get(field).isNull()) {
            return fallback;
        }
        String val = node.get(field).asString();
        return val.isBlank() ? fallback : val.trim();
    }

    private static String rawText(JsonNode node, String field) {
        if (node == null || !node.has(field) || node.get(field).isNull()) {
            return "";
        }
        return node.get(field).asString();
    }

    private static Double nullableDouble(JsonNode node, String field) {
        if (node == null || !node.has(field) || !node.get(field).isNumber()) {
            return null;
        }
        return node.get(field).asDouble();
    }

    private static String truncate(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max) + "\n...(truncated)";
    }
}
