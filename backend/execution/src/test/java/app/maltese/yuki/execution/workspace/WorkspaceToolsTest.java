package app.maltese.yuki.execution.workspace;

import app.maltese.yuki.common.crypto.PathNormalizer;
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
        ManagedWorkspaceFileSystem fs = new ManagedWorkspaceFileSystem(repo, new InMemoryObjectStorage(), null, mapper);
        DefaultToolRegistry registry = new DefaultToolRegistry();
        WorkspaceTools.registerAll(registry, fs, mapper);

        assertThat(registry.listSpecs()).hasSize(6);
        DefaultToolDispatcher dispatcher = new DefaultToolDispatcher(registry, null, null, null, null, mapper);

        UUID userId = UUID.randomUUID();
        ToolExecContext ctx = new ToolExecContext(
                userId, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                1, 1, UUID.randomUUID(), "main", "manage workspace");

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
        assertThat(fs.readFile(userId, "weekly-plan.md")).isEmpty();
    }

    private static final class SimpleRepo implements WorkspaceNodeRepository {
        private final Map<String, WorkspaceNode> map = new ConcurrentHashMap<>();

        @Override
        public Optional<WorkspaceNode> findActiveByPath(UUID u, String p) {
            return Optional.ofNullable(map.get(u + ":" + PathNormalizer.normalizeNonRoot(p)));
        }

        @Override
        public List<WorkspaceNode> listChildren(UUID u, String parent) {
            String np = PathNormalizer.normalizeAllowRoot(parent);
            return map.values().stream()
                    .filter(n -> n.userId().equals(u) && n.parentPath().equals(np))
                    .sorted(Comparator.comparing(WorkspaceNode::name))
                    .toList();
        }

        @Override
        public WorkspaceNode upsertDirectory(UUID u, String p) {
            String np = PathNormalizer.normalizeNonRoot(p);
            return map.computeIfAbsent(u + ":" + np, k -> new WorkspaceNode(
                    UUID.randomUUID(), u, np, PathNormalizer.parentPath(np), PathNormalizer.fileName(np),
                    WorkspaceNodeType.DIRECTORY, "inode/directory", 0, "", 1, "", "", Instant.now(), Instant.now()));
        }

        @Override
        public WorkspaceNode upsertFile(UUID u, String p, String mime, long size, String etag, String expected, String key, String preview) {
            String np = PathNormalizer.normalizeNonRoot(p);
            WorkspaceNode cur = map.get(u + ":" + np);
            if (cur != null && expected != null && !expected.equals(cur.etag())) {
                throw new IllegalStateException("etag mismatch");
            }
            long ver = cur == null ? 1L : cur.version() + 1L;
            WorkspaceNode saved = new WorkspaceNode(
                    cur == null ? UUID.randomUUID() : cur.id(),
                    u, np, PathNormalizer.parentPath(np), PathNormalizer.fileName(np),
                    WorkspaceNodeType.FILE, mime, size, etag, ver, key, preview,
                    cur == null ? Instant.now() : cur.createdAt(), Instant.now());
            map.put(u + ":" + np, saved);
            return saved;
        }

        @Override
        public int softDeleteSubtree(UUID u, String p) {
            String np = PathNormalizer.normalizeNonRoot(p);
            List<String> keys = map.entrySet().stream()
                    .filter(e -> e.getValue().userId().equals(u)
                            && (e.getValue().path().equals(np) || e.getValue().path().startsWith(np + "/")))
                    .map(Map.Entry::getKey)
                    .toList();
            keys.forEach(map::remove);
            return keys.size();
        }

        @Override
        public List<WorkspaceNode> listSubtree(UUID u, String prefix) {
            String np = PathNormalizer.normalizeAllowRoot(prefix);
            return map.values().stream()
                    .filter(n -> n.userId().equals(u) && (np.isEmpty() || n.path().equals(np) || n.path().startsWith(np + "/")))
                    .toList();
        }

        @Override
        public List<WorkspaceNode> searchByPathOrPreview(UUID u, String q, int limit) {
            return List.of();
        }

        @Override
        public WorkspaceNode moveSubtree(UUID u, String from, String to) {
            throw new UnsupportedOperationException();
        }
    }
}
