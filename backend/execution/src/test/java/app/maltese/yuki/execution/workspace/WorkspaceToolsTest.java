package app.maltese.yuki.execution.workspace;

import app.maltese.yuki.common.path.PathNormalizer;
import app.maltese.yuki.domain.tool.ToolExecContext;
import app.maltese.yuki.domain.tool.ToolResult;
import app.maltese.yuki.domain.workspace.WorkspaceNode;
import app.maltese.yuki.domain.workspace.WorkspaceNodeRepository;
import app.maltese.yuki.domain.workspace.WorkspaceNodeType;
import app.maltese.yuki.execution.tool.DefaultToolDispatcher;
import app.maltese.yuki.execution.tool.DefaultToolRegistry;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;

class WorkspaceToolsTest {

    @Test
    void allSixWorkspaceToolsOperateEndToEndThroughDefaultToolDispatcher() {
        ObjectMapper mapper = new ObjectMapper();
        SimpleRepo repo = new SimpleRepo();
        ManagedWorkspaceFileSystem fs = new ManagedWorkspaceFileSystem(repo, new InMemoryObjectStorage());
        DefaultToolRegistry registry = new DefaultToolRegistry();
        WorkspaceTools.registerAll(registry, fs, mapper);

        assertThat(registry.listSpecs()).hasSize(6);
        DefaultToolDispatcher dispatcher = new DefaultToolDispatcher(registry, null, null, null, mapper);

        UUID userId = UUID.randomUUID();
        UUID assistantId = UUID.randomUUID();
        ToolExecContext ctx = new ToolExecContext(
                userId, assistantId, UUID.randomUUID(), UUID.randomUUID(),
                0, 1, 1, UUID.randomUUID(), "main", "manage workspace");

        ToolResult writeRes = dispatcher.execute(ctx, "workspace_write",
                "{\"path\":\"weekly-plan.md\",\"content\":\"# Plan\\n- Build prototype\\n- Walk\\n\"}", 0);
        assertThat(writeRes.error()).isFalse();

        ToolResult editRes = dispatcher.execute(ctx, "workspace_edit",
                "{\"path\":\"weekly-plan.md\",\"old_text\":\"Walk\",\"new_text\":\"Walk after lunch\"}", 1);
        assertThat(editRes.error()).isFalse();

        ToolResult readRes = dispatcher.execute(ctx, "workspace_read",
                "{\"path\":\"weekly-plan.md\",\"start_line\":2,\"end_line\":3}", 2);
        assertThat(readRes.error()).isFalse();
        assertThat(readRes.output()).contains("Walk after lunch");

        ToolResult listRes = dispatcher.execute(ctx, "workspace_list", "{\"path\":\"\",\"depth\":2}", 3);
        assertThat(listRes.error()).isFalse();
        assertThat(listRes.output()).contains("weekly-plan.md");

        ToolResult grepRes = dispatcher.execute(ctx, "workspace_grep", "{\"pattern\":\"prototype\"}", 4);
        assertThat(grepRes.error()).isFalse();
        assertThat(grepRes.output()).contains("Build prototype");

        ToolResult delRes = dispatcher.execute(ctx, "workspace_delete", "{\"path\":\"weekly-plan.md\"}", 5);
        assertThat(delRes.error()).isFalse();
        assertThat(fs.readFile(userId, assistantId, "weekly-plan.md")).isEmpty();
    }

    @Test
    void workspaceReadAttachesImagesAndPdfsThroughEphemeralMediaStore() {
        ObjectMapper mapper = new ObjectMapper();
        SimpleRepo repo = new SimpleRepo();
        ManagedWorkspaceFileSystem fs = new ManagedWorkspaceFileSystem(repo, new InMemoryObjectStorage());
        var ephemeral = app.maltese.yuki.domain.media.EphemeralMediaStore.inMemory(16);
        DefaultToolRegistry registry = new DefaultToolRegistry();
        WorkspaceTools.registerAll(registry, fs, ephemeral, mapper);
        DefaultToolDispatcher dispatcher = new DefaultToolDispatcher(registry, null, null, null, mapper);

        UUID userId = UUID.randomUUID();
        UUID assistantId = UUID.randomUUID();
        fs.writeBinaryFile(userId, assistantId, "reports/invoice.pdf", "%PDF-1.7".getBytes(), "application/pdf", null);

        ToolExecContext ctx = new ToolExecContext(
                userId, assistantId, UUID.randomUUID(), UUID.randomUUID(),
                0, 1, 1, UUID.randomUUID(), "main", "read pdf");
        ToolResult res = dispatcher.execute(ctx, "workspace_read", "{\"path\":\"reports/invoice.pdf\"}", 0);
        assertThat(res.error()).isFalse();
        assertThat(res.output()).contains("\"attached_for_inspection\":true");
        assertThat(res.resolvedInspectMedia()).hasSize(1);
        assertThat(res.resolvedInspectMedia().getFirst().mimeType()).isEqualTo("application/pdf");
        assertThat(ephemeral.load(userId, res.resolvedInspectMedia().getFirst().assetId())).isPresent();
    }

    private static final class SimpleRepo implements WorkspaceNodeRepository {
        private final Map<String, WorkspaceNode> map = new ConcurrentHashMap<>();

        private static String key(UUID u, UUID a, String p) {
            return u + ":" + a + ":" + p;
        }

        @Override
        public Optional<WorkspaceNode> findActiveByPath(UUID u, UUID a, String p) {
            return Optional.ofNullable(map.get(key(u, a, PathNormalizer.normalizeNonRoot(p))));
        }

        @Override
        public List<WorkspaceNode> listChildren(UUID u, UUID a, String parent) {
            String np = PathNormalizer.normalizeAllowRoot(parent);
            return map.values().stream()
                    .filter(n -> n.userId().equals(u) && n.assistantId().equals(a) && n.parentPath().equals(np))
                    .sorted(Comparator.comparing(WorkspaceNode::name))
                    .toList();
        }

        @Override
        public WorkspaceNode upsertDirectory(UUID u, UUID a, String p) {
            String np = PathNormalizer.normalizeNonRoot(p);
            return map.computeIfAbsent(key(u, a, np), k -> new WorkspaceNode(
                    UUID.randomUUID(), u, a, np, PathNormalizer.parentPath(np), PathNormalizer.fileName(np),
                    WorkspaceNodeType.DIRECTORY, "inode/directory", 0, "", 1, "", "", Instant.now(), Instant.now()));
        }

        @Override
        public WorkspaceNode upsertFile(
                UUID u, UUID a, String p, String mime, long size, String etag, String expected, String key, String preview) {
            String np = PathNormalizer.normalizeNonRoot(p);
            String k = key(u, a, np);
            WorkspaceNode cur = map.get(k);
            if (cur != null && expected != null && !expected.equals(cur.etag())) {
                throw new IllegalStateException("etag mismatch");
            }
            long ver = cur == null ? 1L : cur.version() + 1L;
            WorkspaceNode saved = new WorkspaceNode(
                    cur == null ? UUID.randomUUID() : cur.id(),
                    u, a, np, PathNormalizer.parentPath(np), PathNormalizer.fileName(np),
                    WorkspaceNodeType.FILE, mime, size, etag, ver, key, preview,
                    cur == null ? Instant.now() : cur.createdAt(), Instant.now());
            map.put(k, saved);
            return saved;
        }

        @Override
        public int softDeleteSubtree(UUID u, UUID a, String p) {
            String np = PathNormalizer.normalizeNonRoot(p);
            List<String> keys = map.entrySet().stream()
                    .filter(e -> e.getValue().userId().equals(u)
                            && e.getValue().assistantId().equals(a)
                            && (e.getValue().path().equals(np) || e.getValue().path().startsWith(np + "/")))
                    .map(Map.Entry::getKey)
                    .toList();
            keys.forEach(map::remove);
            return keys.size();
        }

        @Override
        public List<WorkspaceNode> listSubtree(UUID u, UUID a, String prefix) {
            String np = PathNormalizer.normalizeAllowRoot(prefix);
            return map.values().stream()
                    .filter(n -> n.userId().equals(u)
                            && n.assistantId().equals(a)
                            && (np.isEmpty() || n.path().equals(np) || n.path().startsWith(np + "/")))
                    .toList();
        }

        @Override
        public List<WorkspaceNode> searchByPathOrPreview(UUID u, UUID a, String q, int limit) {
            return List.of();
        }

        @Override
        public WorkspaceNode moveSubtree(UUID u, UUID a, String from, String to) {
            throw new UnsupportedOperationException();
        }
    }
}
