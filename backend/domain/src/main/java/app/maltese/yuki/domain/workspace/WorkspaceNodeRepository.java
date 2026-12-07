package app.maltese.yuki.domain.workspace;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Persistence repository for managed workspace directory tree metadata.
 */
public interface WorkspaceNodeRepository {

    Optional<WorkspaceNode> findActiveByPath(UUID userId, String normalizedPath);

    List<WorkspaceNode> listChildren(UUID userId, String normalizedParentPath);

    WorkspaceNode upsertDirectory(UUID userId, String normalizedPath);

    /**
     * Inserts or updates a file node, enforcing optimistic ETag check when {@code expectedEtag} is non-null.
     */
    WorkspaceNode upsertFile(
            UUID userId,
            String normalizedPath,
            String mimeType,
            long sizeBytes,
            String newEtag,
            String expectedEtag,
            String storageKey,
            String textPreview);

    int softDeleteSubtree(UUID userId, String normalizedPath);

    List<WorkspaceNode> listSubtree(UUID userId, String normalizedPrefix);

    List<WorkspaceNode> searchByPathOrPreview(UUID userId, String query, int limit);

    WorkspaceNode moveSubtree(UUID userId, String fromPath, String toPath);
}
