package app.maltese.yuki.execution.browser;

import app.maltese.yuki.domain.browser.BrowserProvider;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.JsonObject;
import app.maltese.yuki.domain.tool.ProgramAccess;
import app.maltese.yuki.domain.tool.ToolExecContext;
import app.maltese.yuki.domain.tool.ToolHandler;
import app.maltese.yuki.domain.tool.ToolResult;
import app.maltese.yuki.domain.tool.ToolRisk;
import app.maltese.yuki.domain.tool.ToolSpec;
import app.maltese.yuki.domain.workspace.WorkspaceFileSystem;
import app.maltese.yuki.domain.workspace.WorkspaceNode;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Built-in browser-only sandbox and data-processing shell tools registered in {@code execution}
 * when {@code yuki.browser.enabled=true}.
 *
 * <p>All GUI actions strictly target Chromium via CDP ({@code browser_open}, {@code browser_navigate},
 * {@code browser_snapshot}, {@code browser_act}, {@code browser_eval}), while data processing runs
 * through {@code sandbox_shell} under {@code /workspace} and workspace transfer through {@code sandbox_sync}.
 */
public final class BrowserTools {

    private BrowserTools() {
    }

    public static List<ToolSpec> allSpecs() {
        return List.of(
                BrowserOpenTool.SPEC,
                BrowserNavigateTool.SPEC,
                BrowserSnapshotTool.SPEC,
                BrowserActTool.SPEC,
                BrowserEvalTool.SPEC,
                SandboxShellTool.SPEC,
                SandboxSyncTool.SPEC);
    }

    public static List<ToolHandler> createAll(
            BrowserProvider browserProvider,
            WorkspaceFileSystem workspaceFileSystem,
            ObjectMapper mapper) {
        DomainPreconditions.requireNonNull(browserProvider, "browserProvider");
        ObjectMapper om = mapper == null ? new ObjectMapper() : mapper;
        return List.of(
                new BrowserOpenTool(browserProvider, om),
                new BrowserNavigateTool(browserProvider, om),
                new BrowserSnapshotTool(browserProvider, workspaceFileSystem, om),
                new BrowserActTool(browserProvider, om),
                new BrowserEvalTool(browserProvider, om),
                new SandboxShellTool(browserProvider, om),
                new SandboxSyncTool(browserProvider, om));
    }

    static final class BrowserOpenTool implements ToolHandler {
        private static final ToolSpec SPEC = new ToolSpec(
                "browser_open",
                "Start or resume the assistant's browser sandbox so the user can view or interact with Chromium live.",
                new JsonObject("""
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
                new JsonObject("""
                        {
                          "type": "object",
                          "properties": {
                            "action": {
                              "type": "string",
                              "enum": ["goto", "back", "forward", "reload", "new_tab", "switch_tab", "close_tab", "list_tabs"],
                              "description": "Navigation or tab action."
                            },
                            "url": {"type": "string", "description": "Target URL for goto or new_tab."},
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
                "Inspect the active Chromium tab via CDP: returns interactive elements with refs (e1, e2, ...) for browser_act, visible text summary, and optional PNG screenshot saved under .screenshots/.",
                new JsonObject("""
                        {
                          "type": "object",
                          "properties": {
                            "includeScreenshot": {"type": "boolean", "description": "Whether to capture a CDP PNG screenshot and save it in workspace .screenshots/ (default false)."},
                            "filename": {"type": "string", "description": "Optional filename under .screenshots/ when includeScreenshot=true."},
                            "maxElements": {"type": "integer", "description": "Max interactive elements to return (default 80, max 200)."},
                            "maxTextChars": {"type": "integer", "description": "Max visible text summary characters (default 4000, max 20000)."}
                          }
                        }
                        """),
                ToolRisk.SAFE,
                ProgramAccess.READ);

        private final BrowserProvider provider;
        private final WorkspaceFileSystem workspaceFileSystem;
        private final ObjectMapper mapper;

        BrowserSnapshotTool(
                BrowserProvider provider,
                WorkspaceFileSystem workspaceFileSystem,
                ObjectMapper mapper) {
            this.provider = provider;
            this.workspaceFileSystem = workspaceFileSystem;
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
            int maxElements = args.has("maxElements") && args.get("maxElements").isNumber()
                    ? Math.max(10, Math.min(200, args.get("maxElements").asInt()))
                    : 80;
            int maxTextChars = args.has("maxTextChars") && args.get("maxTextChars").isNumber()
                    ? Math.max(500, Math.min(20_000, args.get("maxTextChars").asInt()))
                    : 4000;

            BrowserProvider.SnapshotResult snap = provider.snapshot(
                    context.userId(),
                    context.assistantId(),
                    new BrowserProvider.SnapshotOptions(includeScreenshot, maxElements, maxTextChars));

            Map<String, Object> out = new LinkedHashMap<>();
            out.put("targetId", snap.targetId());
            out.put("url", snap.url());
            out.put("title", snap.title());
            out.put("elements", snap.elements());
            out.put("textSummary", snap.textSummary());

            if (includeScreenshot && !snap.screenshotBase64().isBlank()) {
                byte[] png = Base64.getDecoder().decode(snap.screenshotBase64());
                out.put("screenshotSizeBytes", png.length);
                if (workspaceFileSystem != null) {
                    String rawName = textOrDefault(args, "filename", "browser-" + Instant.now().toEpochMilli() + ".png");
                    String safeName = rawName.replaceAll("[^a-zA-Z0-9._-]", "_");
                    if (!safeName.endsWith(".png")) {
                        safeName = safeName + ".png";
                    }
                    WorkspaceNode saved = workspaceFileSystem.writeBinaryFile(
                            context.userId(), context.assistantId(), ".screenshots/" + safeName, png, "image/png", null);
                    out.put("screenshotWorkspacePath", saved.path());
                    out.put("screenshotEtag", saved.etag());
                }
            }
            return ToolResult.ok(mapper.writeValueAsString(out));
        }
    }

    static final class BrowserActTool implements ToolHandler {
        private static final ToolSpec SPEC = new ToolSpec(
                "browser_act",
                "Interact with an element in the active Chromium tab via CDP (click, type, fill, press, select, scroll, hover, wait). Prefer element ref from browser_snapshot.",
                new JsonObject("""
                        {
                          "type": "object",
                          "properties": {
                            "action": {
                              "type": "string",
                              "enum": ["click", "type", "fill", "press", "select", "scroll", "hover", "wait"],
                              "description": "Interaction action."
                            },
                            "ref": {"type": "string", "description": "Element ref from browser_snapshot (e.g. e1)."},
                            "selector": {"type": "string", "description": "Fallback CSS selector if ref is not provided."},
                            "text": {"type": "string", "description": "Text to type or fill."},
                            "key": {"type": "string", "description": "Keyboard key name for press (e.g. Enter, Tab, Escape)."},
                            "value": {"type": "string", "description": "Option value for select."},
                            "deltaY": {"type": "integer", "description": "Vertical scroll pixels (positive scrolls down)."},
                            "waitMs": {"type": "integer", "description": "Milliseconds to wait for wait action (max 15000)."}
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
                    rawText(args, "text"),
                    textOrDefault(args, "key", ""),
                    rawText(args, "value"),
                    args.has("deltaY") && args.get("deltaY").isNumber() ? args.get("deltaY").asInt() : 0,
                    args.has("waitMs") && args.get("waitMs").isNumber() ? args.get("waitMs").asInt() : 0);
            BrowserProvider.ActResult res = provider.act(context.userId(), context.assistantId(), req);
            return ToolResult.ok(mapper.writeValueAsString(res));
        }
    }

    static final class BrowserEvalTool implements ToolHandler {
        private static final ToolSpec SPEC = new ToolSpec(
                "browser_eval",
                "Evaluate a JavaScript expression inside the active Chromium page via CDP Runtime.evaluate and return its JSON result.",
                new JsonObject("""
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

    static final class SandboxShellTool implements ToolHandler {
        private static final ToolSpec SPEC = new ToolSpec(
                "sandbox_shell",
                "Run a shell command inside /workspace of the isolated sandbox for data processing (python3, jq, awk, sed, curl, CSV/JSON/text transforms). Do not use this to launch GUI desktop apps.",
                new JsonObject("""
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
                new JsonObject("""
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

    private static String truncate(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max) + "\n...(truncated)";
    }
}
