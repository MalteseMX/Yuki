package app.maltese.yuki.execution.workspace;

import app.maltese.yuki.common.crypto.PathNormalizer;
import app.maltese.yuki.domain.agent.RunEventPublisher;
import app.maltese.yuki.domain.agent.RunEventType;
import app.maltese.yuki.domain.workspace.WorkspaceFileContent;
import app.maltese.yuki.domain.workspace.WorkspaceNode;
import app.maltese.yuki.domain.workspace.WorkspaceNodeRepository;
import app.maltese.yuki.domain.workspace.WorkspaceNodeType;
import app.maltese.yuki.domain.workspace.WorkspaceSearchHit;
import app.maltese.yuki.domain.workspace.WorkspaceTreeNode;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ManagedWorkspaceFileSystemTest {

    @Test
    void writeReadTreeGrepEtagLockAndSseNotificationsWork() {
        UUID userId = UUID.randomUUID();
        InMemoryNodeRepo repo = new InMemoryNodeRepo();
        InMemoryObjectStorage storage = new InMemoryObjectStorage();
        List<String> events = new ArrayList<>();
        RunEventPublisher publisher = new RunEventPublisher() {
            @Override
            public String publishRunEvent(UUID runId, RunEventType type, String dataJson) {
                return "0-0";
            }

            @Override
            public String publishUserEvent(UUID uid, RunEventType type, String dataJson) {
                assertThat(type).isEqualTo(RunEventType.WORKSPACE_TREE_CHANGED);
                events.add(dataJson);
                return "1-0";
            }
        };

        ManagedWorkspaceFileSystem fs = new ManagedWorkspaceFileSystem(repo, storage, publisher, new ObjectMapper());

        // Write nested file -> auto-creates parent directories and emits SSE event.
        WorkspaceNode plan = fs.writeTextFile(
                userId, "daily-planner/weekly-plan.md", "# Weekly Plan\n- Deep work mornings\n", null);
        assertThat(plan.mimeType()).isEqualTo("text/markdown");
        assertThat(plan.etag()).isNotBlank();
        assertThat(events).hasSize(1);
        assertThat(events.get(0)).contains("daily-planner/weekly-plan.md");

        // ETag optimistic lock rejects stale update and accepts exact match.
        assertThatThrownBy(() -> fs.writeTextFile(userId, "daily-planner/weekly-plan.md", "bad", "wrong-etag"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("etag mismatch");

        WorkspaceNode updated = fs.writeTextFile(
                userId, "daily-planner/weekly-plan.md", "# Weekly Plan\n- Deep work mornings\n- Walk after lunch\n",
                plan.etag());
        assertThat(updated.version()).isEqualTo(2L);

        WorkspaceFileContent content = fs.readFile(userId, "daily-planner/weekly-plan.md").orElseThrow();
        assertThat(content.textContent()).contains("Walk after lunch");

        // Lazy tree returns nested structure.
        List<WorkspaceTreeNode> tree = fs.listTree(userId, "", 2);
        assertThat(tree).hasSize(1);
        assertThat(tree.get(0).name()).isEqualTo("daily-planner");
        assertThat(tree.get(0).children()).extracting(WorkspaceTreeNode::name).containsExactly("weekly-plan.md");

        // Grep finds matching line number.
        List<WorkspaceSearchHit> hits = fs.grep(userId, "", "lunch", 10);
        assertThat(hits).hasSize(1);
        assertThat(hits.get(0).lineNumber()).isEqualTo(3);

        // Non-empty directory rejects non-recursive delete, allows recursive delete.
        assertThatThrownBy(() -> fs.delete(userId, "daily-planner", false))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not empty");
        assertThat(fs.delete(userId, "daily-planner", true)).isEqualTo(2);
        assertThat(fs.listTree(userId, "", 2)).isEmpty();
    }

    private static final class InMemoryNodeRepo implements WorkspaceNodeRepository {
        private final Map<String, WorkspaceNode> nodes = new ConcurrentHashMap<>();

        @Override
        public Optional<WorkspaceNode> findActiveByPath(UUID userId, String normalizedPath) {
            return Optional.ofNullable(nodes.get(userId + ":" + PathNormalizer.normalizeNonRoot(normalizedPath)));
        }

        @Override
        public List<WorkspaceNode> listChildren(UUID userId, String normalizedParentPath) {
            String parent = PathNormalizer.normalizeAllowRoot(normalizedParentPath);
            return nodes.values().stream()
                    .filter(n -> n.userId().equals(userId) && n.parentPath().equals(parent))
                    .sorted(Comparator.comparing((WorkspaceNode n) -> n.nodeType().wireValue()).thenComparing(WorkspaceNode::name))
                    .toList();
        }

        @Override
        public WorkspaceNode upsertDirectory(UUID userId, String normalizedPath) {
            String p = PathNormalizer.normalizeNonRoot(normalizedPath);
            return nodes.computeIfAbsent(userId + ":" + p, k -> new WorkspaceNode(
                    UUID.randomUUID(), userId, p, PathNormalizer.parentPath(p), PathNormalizer.fileName(p),
                    WorkspaceNodeType.DIRECTORY, "inode/directory", 0, "", 1, "", "", Instant.now(), Instant.now()));
        }

        @Override
        public WorkspaceNode upsertFile(
                UUID userId, String normalizedPath, String mimeType, long sizeBytes,
                String newEtag, String expectedEtag, String storageKey, String textPreview) {
            String p = PathNormalizer.normalizeNonRoot(normalizedPath);
            String key = userId + ":" + p;
            WorkspaceNode existing = nodes.get(key);
            if (existing != null) {
                if (expectedEtag != null && !expectedEtag.equals(existing.etag())) {
                    throw new IllegalStateException("etag mismatch");
                }
                WorkspaceNode updated = new WorkspaceNode(
                        existing.id(), userId, p, existing.parentPath(), existing.name(),
                        WorkspaceNodeType.FILE, mimeType, sizeBytes, newEtag, existing.version() + 1,
                        storageKey, textPreview, existing.createdAt(), Instant.now());
                nodes.put(key, updated);
                return updated;
            }
            WorkspaceNode created = new WorkspaceNode(
                    UUID.randomUUID(), userId, p, PathNormalizer.parentPath(p), PathNormalizer.fileName(p),
                    WorkspaceNodeType.FILE, mimeType, sizeBytes, newEtag, 1,
                    storageKey, textPreview, Instant.now(), Instant.now());
            nodes.put(key, created);
            return created;
        }

        @Override
        public int softDeleteSubtree(UUID userId, String normalizedPath) {
            String p = PathNormalizer.normalizeNonRoot(normalizedPath);
            List<String> keys = nodes.entrySet().stream()
                    .filter(e -> e.getValue().userId().equals(userId)
                            && (e.getValue().path().equals(p) || e.getValue().path().startsWith(p + "/")))
                    .map(Map.Entry::getKey)
                    .toList();
            keys.forEach(nodes::remove);
            return keys.size();
        }

        @Override
        public List<WorkspaceNode> listSubtree(UUID userId, String normalizedPrefix) {
            String p = PathNormalizer.normalizeAllowRoot(normalizedPrefix);
            return nodes.values().stream()
                    .filter(n -> n.userId().equals(userId)
                            && (p.isEmpty() || n.path().equals(p) || n.path().startsWith(p + "/")))
                    .toList();
        }

        @Override
        public List<WorkspaceNode> searchByPathOrPreview(UUID userId, String query, int limit) {
            return nodes.values().stream()
                    .filter(n -> n.userId().equals(userId)
                            && (n.path().contains(query) || n.textPreview().contains(query)))
                    .limit(limit)
                    .toList();
        }

        @Override
        public WorkspaceNode moveSubtree(UUID userId, String fromPath, String toPath) {
            throw new UnsupportedOperationException();
        }
    }
}
