package app.maltese.yuki.domain.workspace;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Persistence repository for per-assistant managed workspace directory tree metadata.
 */
public interface WorkspaceNodeRepository {

    Optional<WorkspaceNode> findActiveByPath(UUID userId, UUID assistantId, String normalizedPath);

    List<WorkspaceNode> listChildren(UUID userId, UUID assistantId, String normalizedParentPath);

    WorkspaceNode upsertDirectory(UUID userId, UUID assistantId, String normalizedPath);

    /**
     * Inserts or updates a file node, enforcing optimistic ETag check when {@code expectedEtag} is non-null.
     */
    WorkspaceNode upsertFile(
            UUID userId,
            UUID assistantId,
            String normalizedPath,
            String mimeType,
            long sizeBytes,
            String newEtag,
            String expectedEtag,
            String storageKey,
            String textPreview);

    int softDeleteSubtree(UUID userId, UUID assistantId, String normalizedPath);

    List<WorkspaceNode> listSubtree(UUID userId, UUID assistantId, String normalizedPrefix);

    List<WorkspaceNode> searchByPathOrPreview(UUID userId, UUID assistantId, String query, int limit);

    WorkspaceNode moveSubtree(UUID userId, UUID assistantId, String fromPath, String toPath);
}
