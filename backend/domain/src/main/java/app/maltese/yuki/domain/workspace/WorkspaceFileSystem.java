package app.maltese.yuki.domain.workspace;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * High-level per-assistant managed workspace filesystem port combining PG metadata, RustFS content storage,
 * and optimistic ETag locking.
 */
public interface WorkspaceFileSystem {

    List<WorkspaceTreeNode> listTree(UUID userId, UUID assistantId, String path, int depth);

    Optional<WorkspaceFileContent> readFile(UUID userId, UUID assistantId, String path);

    WorkspaceNode writeTextFile(UUID userId, UUID assistantId, String path, String content, String expectedEtag);

    WorkspaceNode writeBinaryFile(UUID userId, UUID assistantId, String path, byte[] bytes, String mimeType, String expectedEtag);

    WorkspaceNode mkdir(UUID userId, UUID assistantId, String path);

    WorkspaceNode move(UUID userId, UUID assistantId, String fromPath, String toPath);

    int delete(UUID userId, UUID assistantId, String path, boolean recursive);

    List<WorkspaceSearchHit> search(UUID userId, UUID assistantId, String query, int limit);

    List<WorkspaceSearchHit> grep(UUID userId, UUID assistantId, String pathPrefix, String pattern, int maxMatches);
}
