package app.maltese.yuki.execution.desktop;

import app.maltese.yuki.domain.desktop.DesktopProvider;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Phase 8 built-in cloud desktop tools registered in {@code execution} when {@code yuki.desktop.enabled=true}.
 * All tool invocations pass through {@code DefaultToolDispatcher}'s unified AVC + LLM Reviewer + User Approval gate.
 */
public final class DesktopTools {

    private DesktopTools() {
    }

    public static List<ToolHandler> createAll(
            DesktopProvider desktopProvider,
            WorkspaceFileSystem workspaceFileSystem,
            ObjectMapper mapper) {
        DomainPreconditions.requireNonNull(desktopProvider, "desktopProvider");
        ObjectMapper om = mapper == null ? new ObjectMapper() : mapper;
        return List.of(
                new DesktopOpenTool(desktopProvider, om),
                new DesktopExecTool(desktopProvider, om),
                new DesktopScreenshotTool(desktopProvider, workspaceFileSystem, om),
                new DesktopSyncTool(desktopProvider, om));
    }

    static final class DesktopOpenTool implements ToolHandler {
        private static final ToolSpec SPEC = new ToolSpec(
                "desktop_open",
                "Start or resume the assistant's cloud desktop VM so the user can view or interact with it.",
                new JsonObject("""
                        {
                          "type": "object",
                          "properties": {
                            "label": {"type": "string", "description": "Optional short label shown on the chat desktop entry chip."}
                          }
                        }
                        """),
                ToolRisk.SAFE,
                ProgramAccess.NONE);

        private final DesktopProvider provider;
        private final ObjectMapper mapper;

        DesktopOpenTool(DesktopProvider provider, ObjectMapper mapper) {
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
            String label = args.has("label") && !args.get("label").isNull() && !args.get("label").asString().isBlank()
                    ? args.get("label").asString().trim()
                    : "打开云桌面";
            DesktopProvider.StartResult started = provider.startOrResume(context.userId(), context.assistantId());
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("status", started.desktop().status().wireValue());
            out.put("externalId", started.desktop().externalId());
            out.put("runtimeRemainingSec", started.viewer().runtimeRemainingSec());
            out.put("desktopEntry", Map.of(
                    "type", "desktop_entry",
                    "assistantId", context.assistantId().toString(),
                    "label", label));
            return ToolResult.ok(mapper.writeValueAsString(out));
        }
    }

    static final class DesktopExecTool implements ToolHandler {
        private static final ToolSpec SPEC = new ToolSpec(
                "desktop_exec",
                "Execute a bash command inside the assistant's isolated cloud desktop sandbox.",
                new JsonObject("""
                        {
                          "type": "object",
                          "properties": {
                            "command": {"type": "string", "description": "Shell command to run via /bin/bash -lc."},
                            "timeoutSeconds": {"type": "integer", "description": "Optional timeout in seconds (5..300, default 60)."}
                          },
                          "required": ["command"]
                        }
                        """),
                ToolRisk.REVIEW_REQUIRED,
                ProgramAccess.WRITE);

        private final DesktopProvider provider;
        private final ObjectMapper mapper;

        DesktopExecTool(DesktopProvider provider, ObjectMapper mapper) {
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
            String command = args.has("command") && !args.get("command").isNull() ? args.get("command").asString() : "";
            if (command.isBlank()) {
                return ToolResult.failed("command must not be blank");
            }
            int timeout = args.has("timeoutSeconds") && args.get("timeoutSeconds").isNumber()
                    ? Math.max(5, Math.min(300, args.get("timeoutSeconds").asInt()))
                    : 60;
            DesktopProvider.ExecResult result = provider.execCommand(
                    context.userId(), context.assistantId(), command, timeout);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("exitCode", result.exitCode());
            out.put("stdout", truncate(result.stdout(), 16_000));
            out.put("stderr", truncate(result.stderr(), 8_000));
            return ToolResult.ok(mapper.writeValueAsString(out));
        }
    }

    static final class DesktopScreenshotTool implements ToolHandler {
        private static final ToolSpec SPEC = new ToolSpec(
                "desktop_screenshot",
                "Capture a PNG screenshot of the assistant's cloud desktop and save it under .screenshots/ in the workspace.",
                new JsonObject("""
                        {
                          "type": "object",
                          "properties": {
                            "filename": {"type": "string", "description": "Optional filename under .screenshots/ (e.g. step1.png)."}
                          }
                        }
                        """),
                ToolRisk.SAFE,
                ProgramAccess.READ);

        private final DesktopProvider provider;
        private final WorkspaceFileSystem workspaceFileSystem;
        private final ObjectMapper mapper;

        DesktopScreenshotTool(DesktopProvider provider, WorkspaceFileSystem workspaceFileSystem, ObjectMapper mapper) {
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
            byte[] png = provider.captureScreenshot(context.userId(), context.assistantId());
            String name = args.has("filename") && !args.get("filename").isNull() && !args.get("filename").asString().isBlank()
                    ? args.get("filename").asString().trim().replaceAll("[^a-zA-Z0-9._-]", "_")
                    : "screen-" + Instant.now().toEpochMilli() + ".png";
            if (!name.endsWith(".png")) {
                name = name + ".png";
            }
            String path = ".screenshots/" + name;
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("sizeBytes", png.length);
            if (workspaceFileSystem != null) {
                WorkspaceNode saved = workspaceFileSystem.writeBinaryFile(
                        context.userId(), context.assistantId(), path, png, "image/png", null);
                out.put("workspacePath", saved.path());
                out.put("etag", saved.etag());
            }
            return ToolResult.ok(mapper.writeValueAsString(out));
        }
    }

    static final class DesktopSyncTool implements ToolHandler {
        private static final ToolSpec SPEC = new ToolSpec(
                "desktop_sync",
                "Synchronize files between the assistant's persistent workspace and /workspace inside the cloud desktop.",
                new JsonObject("""
                        {
                          "type": "object",
                          "properties": {
                            "direction": {
                              "type": "string",
                              "enum": ["to_desktop", "to_workspace", "both"],
                              "description": "Sync direction (default both)."
                            }
                          }
                        }
                        """),
                ToolRisk.SAFE,
                ProgramAccess.WRITE);

        private final DesktopProvider provider;
        private final ObjectMapper mapper;

        DesktopSyncTool(DesktopProvider provider, ObjectMapper mapper) {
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
            String dir = args.has("direction") && !args.get("direction").isNull()
                    ? args.get("direction").asString().trim().toLowerCase()
                    : "both";
            int uploaded = 0;
            int downloaded = 0;
            int skipped = 0;
            if ("to_desktop".equals(dir) || "both".equals(dir)) {
                DesktopProvider.SyncStats s = provider.syncWorkspaceToDesktop(context.userId(), context.assistantId());
                uploaded += s.uploaded();
                skipped += s.skipped();
            }
            if ("to_workspace".equals(dir) || "both".equals(dir)) {
                DesktopProvider.SyncStats s = provider.syncDesktopToWorkspace(context.userId(), context.assistantId());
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

    private static String truncate(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max) + "\n...(truncated)";
    }
}
