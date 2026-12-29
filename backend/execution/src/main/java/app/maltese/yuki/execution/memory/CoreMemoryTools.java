package app.maltese.yuki.execution.memory;

import app.maltese.yuki.domain.memory.CoreMemoryAuthor;
import app.maltese.yuki.domain.memory.CoreMemoryEntry;
import app.maltese.yuki.domain.memory.CoreMemoryRepository;
import app.maltese.yuki.domain.memory.CoreMemoryRevision;
import app.maltese.yuki.domain.shared.RawJson;
import app.maltese.yuki.domain.tool.ProgramAccess;
import app.maltese.yuki.domain.tool.ToolExecContext;
import app.maltese.yuki.domain.tool.ToolHandler;
import app.maltese.yuki.domain.tool.ToolRegistry;
import app.maltese.yuki.domain.tool.ToolResult;
import app.maltese.yuki.domain.tool.ToolRisk;
import app.maltese.yuki.domain.tool.ToolSpec;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static app.maltese.yuki.execution.memory.MemoryToolJson.text;

/**
 * L1 Core Memory tools (main assistant only): {@code core_memory_upsert} and {@code core_memory_delete}.
 */
final class CoreMemoryTools {

    private CoreMemoryTools() {
    }

    static List<ToolSpec> specs() {
        return List.of(UpsertTool.SPEC, DeleteTool.SPEC);
    }

    static void register(ToolRegistry registry, CoreMemoryRepository coreMemory, ObjectMapper mapper) {
        if (coreMemory == null) {
            return;
        }
        registry.register(new UpsertTool(coreMemory, mapper));
        registry.register(new DeleteTool(coreMemory, mapper));
    }

    private static final class UpsertTool implements ToolHandler {
        private static final ToolSpec SPEC = new ToolSpec(
                "core_memory_upsert",
                "Create or update a persistent L1 Core Memory entry for the current assistant.",
                new RawJson("""
                        {
                          "type": "object",
                          "properties": {
                            "section": {"type": "string", "description": "Section slug (e.g. user_profile, preferences, projects)."},
                            "title": {"type": "string", "description": "Optional human-readable section title."},
                            "key": {"type": "string", "description": "Unique entry key within the section."},
                            "content": {"type": "string", "description": "Concise factual value to remember."}
                          },
                          "required": ["section", "key", "content"]
                        }
                        """),
                ToolRisk.SAFE,
                ProgramAccess.WRITE);

        private final CoreMemoryRepository repo;
        private final ObjectMapper mapper;

        UpsertTool(CoreMemoryRepository repo, ObjectMapper mapper) {
            this.repo = repo;
            this.mapper = mapper;
        }

        @Override
        public ToolSpec spec() {
            return SPEC;
        }

        @Override
        public ToolResult execute(ToolExecContext ctx, String argumentsJson) {
            if (ctx.isSubAgent()) {
                return ToolResult.failed("core_memory_upsert is forbidden for sub-agents (depth=" + ctx.depth() + ")");
            }
            JsonNode args = mapper.readTree(argumentsJson);
            CoreMemoryEntry saved = repo.upsertEntry(
                    ctx.userId(), ctx.assistantId(),
                    text(args, "section"), text(args, "title"), text(args, "key"), text(args, "content"),
                    CoreMemoryAuthor.MAIN_AGENT, ctx.runId(), ctx.stepNo());
            return ToolResult.ok(mapper.writeValueAsString(Map.of(
                    "entryId", saved.id().toString(),
                    "rev", saved.rev(),
                    "key", saved.entryKey())));
        }
    }

    private static final class DeleteTool implements ToolHandler {
        private static final ToolSpec SPEC = new ToolSpec(
                "core_memory_delete",
                "Delete an obsolete L1 Core Memory entry by section and key.",
                new RawJson("""
                        {
                          "type": "object",
                          "properties": {
                            "section": {"type": "string", "description": "Section slug."},
                            "key": {"type": "string", "description": "Entry key to delete."}
                          },
                          "required": ["section", "key"]
                        }
                        """),
                ToolRisk.SAFE,
                ProgramAccess.WRITE);

        private final CoreMemoryRepository repo;
        private final ObjectMapper mapper;

        DeleteTool(CoreMemoryRepository repo, ObjectMapper mapper) {
            this.repo = repo;
            this.mapper = mapper;
        }

        @Override
        public ToolSpec spec() {
            return SPEC;
        }

        @Override
        public ToolResult execute(ToolExecContext ctx, String argumentsJson) {
            if (ctx.isSubAgent()) {
                return ToolResult.failed("core_memory_delete is forbidden for sub-agents (depth=" + ctx.depth() + ")");
            }
            JsonNode args = mapper.readTree(argumentsJson);
            Optional<CoreMemoryRevision> deleted = repo.deleteEntryByKey(
                    ctx.userId(), ctx.assistantId(), text(args, "section"), text(args, "key"),
                    CoreMemoryAuthor.MAIN_AGENT, ctx.runId(), ctx.stepNo());
            return ToolResult.ok(mapper.writeValueAsString(Map.of(
                    "deleted", deleted.isPresent(),
                    "rev", deleted.map(CoreMemoryRevision::rev).orElse(0L))));
        }
    }
}
