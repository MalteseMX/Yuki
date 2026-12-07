package app.maltese.yuki.domain.workspace;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * High-level managed workspace filesystem port combining PG metadata, RustFS content storage,
 * optimistic ETag locking, and SSE tree-change notifications.
 */
public interface WorkspaceFileSystem {

    List<WorkspaceTreeNode> listTree(UUID userId, String path, int depth);

    Optional<WorkspaceFileContent> readFile(UUID userId, String path);

    WorkspaceNode writeTextFile(UUID userId, String path, String content, String expectedEtag);

    WorkspaceNode writeBinaryFile(UUID userId, String path, byte[] bytes, String mimeType, String expectedEtag);

    WorkspaceNode mkdir(UUID userId, String path);

    WorkspaceNode move(UUID userId, String fromPath, String toPath);

    int delete(UUID userId, String path, boolean recursive);

    List<WorkspaceSearchHit> search(UUID userId, String query, int limit);

    List<WorkspaceSearchHit> grep(UUID userId, String pathPrefix, String pattern, int maxMatches);
}
