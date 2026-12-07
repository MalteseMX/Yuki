package app.maltese.yuki.domain.workspace;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record WorkspaceTreeNode(
        UUID id,
        String path,
        String parentPath,
        String name,
        WorkspaceNodeType nodeType,
        String mimeType,
        long sizeBytes,
        String etag,
        long version,
        Instant updatedAt,
        boolean hasChildren,
        List<WorkspaceTreeNode> children
) {

    public WorkspaceTreeNode {
        children = children == null ? List.of() : List.copyOf(children);
    }

    public static WorkspaceTreeNode from(WorkspaceNode node, boolean hasChildren, List<WorkspaceTreeNode> children) {
        return new WorkspaceTreeNode(
                node.id(),
                node.path(),
                node.parentPath(),
                node.name(),
                node.nodeType(),
                node.mimeType(),
                node.sizeBytes(),
                node.etag(),
                node.version(),
                node.updatedAt(),
                hasChildren,
                children);
    }
}
