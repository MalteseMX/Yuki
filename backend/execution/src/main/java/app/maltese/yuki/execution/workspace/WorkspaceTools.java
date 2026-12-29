package app.maltese.yuki.execution.workspace;

import app.maltese.yuki.domain.media.EphemeralMediaStore;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.RawJson;
import app.maltese.yuki.domain.tool.InspectMediaRef;
import app.maltese.yuki.domain.tool.ProgramAccess;
import app.maltese.yuki.domain.tool.ToolExecContext;
import app.maltese.yuki.domain.tool.ToolHandler;
import app.maltese.yuki.domain.tool.ToolRegistry;
import app.maltese.yuki.domain.tool.ToolResult;
import app.maltese.yuki.domain.tool.ToolRisk;
import app.maltese.yuki.domain.tool.ToolSpec;
import app.maltese.yuki.domain.workspace.WorkspaceFileContent;
import app.maltese.yuki.domain.workspace.WorkspaceFileSystem;
import app.maltese.yuki.domain.workspace.WorkspaceNode;
import app.maltese.yuki.domain.workspace.WorkspaceSearchHit;
import app.maltese.yuki.domain.workspace.WorkspaceTreeNode;
import app.maltese.yuki.execution.media.StorageMediaHydrator;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Registers the 6 built-in persistent workspace tools ({@code workspace_list}, {@code workspace_read},
 * {@code workspace_write}, {@code workspace_edit}, {@code workspace_delete}, {@code workspace_grep}).
 */
public final class WorkspaceTools {

    private static final ToolSpec LIST_SPEC = new ToolSpec(
            "workspace_list",
            "List files and directories in the user's persistent workspace tree.",
            new RawJson("""
                    {
                      "type": "object",
                      "properties": {
                        "path": {"type": "string", "description": "Relative directory path (empty for root)."},
                        "depth": {"type": "integer", "description": "Tree expansion depth (1-8, default 2)."}
                      }
                    }
                    """),
            ToolRisk.SAFE,
            ProgramAccess.READ);

    private static final ToolSpec READ_SPEC = new ToolSpec(
            "workspace_read",
            "Read a file from the user's workspace with optional line range and ETag.",
            new RawJson("""
                    {
                      "type": "object",
                      "properties": {
                        "path": {"type": "string", "description": "Normalized workspace file path."},
                        "start_line": {"type": "integer", "description": "1-based start line (inclusive)."},
                        "end_line": {"type": "integer", "description": "1-based end line (inclusive)."}
                      },
                      "required": ["path"]
                    }
                    """),
            ToolRisk.SAFE,
            ProgramAccess.READ);

    private static final ToolSpec WRITE_SPEC = new ToolSpec(
            "workspace_write",
            "Create or overwrite a text file in the user's workspace (automatically creates parent directories and refreshes the UI file tree).",
            new RawJson("""
                    {
                      "type": "object",
                      "properties": {
                        "path": {"type": "string", "description": "Workspace file path (e.g. weekly-plan.md)."},
                        "content": {"type": "string", "description": "Full UTF-8 file content."},
                        "expected_etag": {"type": "string", "description": "Optional optimistic concurrency ETag."}
                      },
                      "required": ["path", "content"]
                    }
                    """),
            ToolRisk.SAFE,
            ProgramAccess.WRITE);

    private static final ToolSpec EDIT_SPEC = new ToolSpec(
            "workspace_edit",
            "Replace exact text inside an existing workspace file safely using ETag optimistic locking.",
            new RawJson("""
                    {
                      "type": "object",
                      "properties": {
                        "path": {"type": "string"},
                        "old_text": {"type": "string"},
                        "new_text": {"type": "string"},
                        "replace_all": {"type": "boolean"}
                      },
                      "required": ["path", "old_text", "new_text"]
                    }
                    """),
            ToolRisk.SAFE,
            ProgramAccess.WRITE);

    private static final ToolSpec DELETE_SPEC = new ToolSpec(
            "workspace_delete",
            "Delete a file or directory from the user's workspace.",
            new RawJson("""
                    {
                      "type": "object",
                      "properties": {
                        "path": {"type": "string"},
                        "recursive": {"type": "boolean"}
                      },
                      "required": ["path"]
                    }
                    """),
            ToolRisk.SAFE,
            ProgramAccess.WRITE);

    private static final ToolSpec GREP_SPEC = new ToolSpec(
            "workspace_grep",
            "Search text files in the user's workspace by keyword or regular expression.",
            new RawJson("""
                    {
                      "type": "object",
                      "properties": {
                        "pattern": {"type": "string"},
                        "path": {"type": "string", "description": "Optional directory prefix to scope search."},
                        "max_matches": {"type": "integer"}
                      },
                      "required": ["pattern"]
                    }
                    """),
            ToolRisk.SAFE,
            ProgramAccess.READ);

    private WorkspaceTools() {
    }

    public static List<ToolSpec> allSpecs() {
        return List.of(LIST_SPEC, READ_SPEC, WRITE_SPEC, EDIT_SPEC, DELETE_SPEC, GREP_SPEC);
    }

    public static void registerAll(ToolRegistry registry, WorkspaceFileSystem fs, ObjectMapper mapper) {
        registerAll(registry, fs, null, mapper);
    }

    public static void registerAll(
            ToolRegistry registry,
            WorkspaceFileSystem fs,
            EphemeralMediaStore ephemeralMediaStore,
            ObjectMapper mapper) {
        DomainPreconditions.requireNonNull(registry, "registry");
        DomainPreconditions.requireNonNull(fs, "fs");
        ObjectMapper om = mapper == null ? new ObjectMapper() : mapper;

        registry.register(listTool(fs, om));
        registry.register(readTool(fs, ephemeralMediaStore, om));
        registry.register(writeTool(fs, om));
        registry.register(editTool(fs, om));
        registry.register(deleteTool(fs, om));
        registry.register(grepTool(fs, om));
    }

    private static ToolHandler listTool(WorkspaceFileSystem fs, ObjectMapper om) {
        return new ToolHandler() {
            @Override
            public ToolSpec spec() {
                return LIST_SPEC;
            }

            @Override
            public ToolResult execute(ToolExecContext ctx, String argumentsJson) {
                JsonNode args = om.readTree(argumentsJson);
                String path = optString(args, "path", "");
                int depth = optInt(args, "depth", 2);
                List<WorkspaceTreeNode> nodes = fs.listTree(ctx.userId(), ctx.assistantId(), path, depth);
                return ToolResult.ok(om.writeValueAsString(Map.of("path", path, "entries", nodes)));
            }
        };
    }

    private static ToolHandler readTool(
            WorkspaceFileSystem fs,
            EphemeralMediaStore ephemeralMediaStore,
            ObjectMapper om) {
        return new ToolHandler() {
            @Override
            public ToolSpec spec() {
                return READ_SPEC;
            }

            @Override
            public ToolResult execute(ToolExecContext ctx, String argumentsJson) {
                JsonNode args = om.readTree(argumentsJson);
                String path = optString(args, "path", "");
                Optional<WorkspaceFileContent> contentOpt = fs.readFile(ctx.userId(), ctx.assistantId(), path);
                if (contentOpt.isEmpty()) {
                    return ToolResult.failed("File not found: " + path);
                }
                WorkspaceFileContent file = contentOpt.get();
                String resolvedMime = resolveMediaMime(file.node().mimeType(), file.node().path());
                if (StorageMediaHydrator.isSupportedMultimodalMime(resolvedMime)
                        && ephemeralMediaStore != null
                        && file.bytes().length > 0) {
                    if (file.bytes().length > EphemeralMediaStore.MAX_BYTES) {
                        return ToolResult.failed("Binary media file exceeds inline inspection limit ("
                                + EphemeralMediaStore.MAX_BYTES + " bytes): " + file.node().path());
                    }
                    String filename = extractFilename(file.node().path());
                    UUID mediaId = ephemeralMediaStore.store(ctx.userId(), resolvedMime, filename, file.bytes());
                    Map<String, Object> out = new LinkedHashMap<>();
                    out.put("path", file.node().path());
                    out.put("mime_type", resolvedMime);
                    out.put("size_bytes", file.node().sizeBytes());
                    out.put("etag", file.node().etag());
                    out.put("attached_for_inspection", true);
                    out.put("media_id", mediaId.toString());
                    return ToolResult.okWithMedia(
                            om.writeValueAsString(out),
                            List.of(InspectMediaRef.of(mediaId, resolvedMime, filename)));
                }
                String text = file.textContent();
                int startLine = optInt(args, "start_line", 0);
                int endLine = optInt(args, "end_line", 0);
                if (startLine > 0 || endLine > 0) {
                    String[] lines = text.split("\r?\n", -1);
                    int s = Math.max(1, startLine <= 0 ? 1 : startLine);
                    int e = Math.min(lines.length, endLine <= 0 ? lines.length : endLine);
                    StringBuilder sliced = new StringBuilder();
                    for (int i = s; i <= e; i++) {
                        sliced.append(i).append(": ").append(lines[i - 1]).append('\n');
                    }
                    text = sliced.toString();
                }
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("path", file.node().path());
                out.put("mime_type", file.node().mimeType());
                out.put("size_bytes", file.node().sizeBytes());
                out.put("etag", file.node().etag());
                out.put("content", text);
                return ToolResult.ok(om.writeValueAsString(out));
            }
        };
    }

    private static String resolveMediaMime(String declaredMime, String path) {
        String normalized = declaredMime == null ? "" : declaredMime.trim().toLowerCase(Locale.ROOT);
        if (StorageMediaHydrator.isSupportedMultimodalMime(normalized)) {
            return normalized;
        }
        String lower = path == null ? "" : path.trim().toLowerCase(Locale.ROOT);
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "image/jpeg";
        if (lower.endsWith(".webp")) return "image/webp";
        if (lower.endsWith(".gif")) return "image/gif";
        if (lower.endsWith(".pdf")) return "application/pdf";
        if (lower.endsWith(".mp3")) return "audio/mpeg";
        if (lower.endsWith(".wav")) return "audio/wav";
        if (lower.endsWith(".m4a")) return "audio/mp4";
        if (lower.endsWith(".ogg")) return "audio/ogg";
        return normalized;
    }

    private static String extractFilename(String path) {
        if (path == null || path.isBlank()) {
            return "file";
        }
        int idx = path.lastIndexOf('/');
        return idx >= 0 && idx + 1 < path.length() ? path.substring(idx + 1) : path;
    }

    private static ToolHandler writeTool(WorkspaceFileSystem fs, ObjectMapper om) {
        return new ToolHandler() {
            @Override
            public ToolSpec spec() {
                return WRITE_SPEC;
            }

            @Override
            public ToolResult execute(ToolExecContext ctx, String argumentsJson) {
                JsonNode args = om.readTree(argumentsJson);
                String path = optString(args, "path", "");
                String content = optString(args, "content", "");
                String etag = optNullableString(args, "expected_etag");
                WorkspaceNode saved = fs.writeTextFile(ctx.userId(), ctx.assistantId(), path, content, etag);
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("path", saved.path());
                out.put("etag", saved.etag());
                out.put("size_bytes", saved.sizeBytes());
                out.put("version", saved.version());
                return ToolResult.ok(om.writeValueAsString(out));
            }
        };
    }

    private static ToolHandler editTool(WorkspaceFileSystem fs, ObjectMapper om) {
        return new ToolHandler() {
            @Override
            public ToolSpec spec() {
                return EDIT_SPEC;
            }

            @Override
            public ToolResult execute(ToolExecContext ctx, String argumentsJson) {
                JsonNode args = om.readTree(argumentsJson);
                String path = optString(args, "path", "");
                String oldText = optString(args, "old_text", "");
                String newText = optString(args, "new_text", "");
                boolean replaceAll = args.has("replace_all") && args.get("replace_all").asBoolean(false);
                if (oldText.isEmpty()) {
                    return ToolResult.failed("old_text must not be empty");
                }
                Optional<WorkspaceFileContent> existingOpt = fs.readFile(ctx.userId(), ctx.assistantId(), path);
                if (existingOpt.isEmpty()) {
                    return ToolResult.failed("File not found: " + path);
                }
                WorkspaceFileContent existing = existingOpt.get();
                String original = existing.textContent();
                if (!original.contains(oldText)) {
                    return ToolResult.failed("old_text not found in " + path);
                }
                String updatedText = replaceAll
                        ? original.replace(oldText, newText)
                        : replaceFirstLiteral(original, oldText, newText);
                WorkspaceNode saved = fs.writeTextFile(ctx.userId(), ctx.assistantId(), path, updatedText, existing.node().etag());
                return ToolResult.ok(om.writeValueAsString(Map.of(
                        "path", saved.path(),
                        "etag", saved.etag(),
                        "version", saved.version())));
            }
        };
    }

    private static ToolHandler deleteTool(WorkspaceFileSystem fs, ObjectMapper om) {
        return new ToolHandler() {
            @Override
            public ToolSpec spec() {
                return DELETE_SPEC;
            }

            @Override
            public ToolResult execute(ToolExecContext ctx, String argumentsJson) {
                JsonNode args = om.readTree(argumentsJson);
                String path = optString(args, "path", "");
                boolean recursive = args.has("recursive") && args.get("recursive").asBoolean(false);
                int count = fs.delete(ctx.userId(), ctx.assistantId(), path, recursive);
                return ToolResult.ok(om.writeValueAsString(Map.of("path", path, "deleted_count", count)));
            }
        };
    }

    private static ToolHandler grepTool(WorkspaceFileSystem fs, ObjectMapper om) {
        return new ToolHandler() {
            @Override
            public ToolSpec spec() {
                return GREP_SPEC;
            }

            @Override
            public ToolResult execute(ToolExecContext ctx, String argumentsJson) {
                JsonNode args = om.readTree(argumentsJson);
                String pattern = optString(args, "pattern", "");
                String path = optString(args, "path", "");
                int maxMatches = optInt(args, "max_matches", 50);
                List<WorkspaceSearchHit> hits = fs.grep(ctx.userId(), ctx.assistantId(), path, pattern, maxMatches);
                List<Map<String, Object>> serialized = hits.stream()
                        .map(h -> Map.<String, Object>of(
                                "path", h.node().path(),
                                "line", h.lineNumber(),
                                "snippet", h.snippet()))
                        .toList();
                return ToolResult.ok(om.writeValueAsString(Map.of("matches", serialized)));
            }
        };
    }

    private static String replaceFirstLiteral(String source, String target, String replacement) {
        int idx = source.indexOf(target);
        if (idx < 0) {
            return source;
        }
        return source.substring(0, idx) + replacement + source.substring(idx + target.length());
    }

    private static String optString(JsonNode node, String field, String fallback) {
        JsonNode c = node.get(field);
        return (c == null || c.isNull()) ? fallback : c.asString();
    }

    private static String optNullableString(JsonNode node, String field) {
        JsonNode c = node.get(field);
        if (c == null || c.isNull()) {
            return null;
        }
        String s = c.asString();
        return s.isBlank() ? null : s;
    }

    private static int optInt(JsonNode node, String field, int fallback) {
        JsonNode c = node.get(field);
        return (c == null || c.isNull() || !c.isNumber()) ? fallback : c.asInt();
    }
}
