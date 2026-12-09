package app.maltese.yuki.domain.workspace;

import app.maltese.yuki.common.crypto.PathNormalizer;
import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.time.Instant;
import java.util.UUID;

public record WorkspaceNode(
        UUID id,
        UUID userId,
        UUID assistantId,
        String path,
        String parentPath,
        String name,
        WorkspaceNodeType nodeType,
        String mimeType,
        long sizeBytes,
        String etag,
        long version,
        String storageKey,
        String textPreview,
        Instant createdAt,
        Instant updatedAt
) {

    public WorkspaceNode {
        DomainPreconditions.requireNonNull(id, "id");
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        path = PathNormalizer.normalizeNonRoot(path);
        parentPath = PathNormalizer.normalizeAllowRoot(parentPath);
        DomainPreconditions.requireNonBlank(name, "name");
        DomainPreconditions.requireNonNull(nodeType, "nodeType");
        mimeType = (mimeType == null || mimeType.isBlank()) ? "application/octet-stream" : mimeType;
        DomainPreconditions.requireNonNegative(sizeBytes, "sizeBytes");
        etag = etag == null ? "" : etag;
        DomainPreconditions.requirePositive(version, "version");
        storageKey = storageKey == null ? "" : storageKey;
        textPreview = textPreview == null ? "" : textPreview;
        DomainPreconditions.requireNonNull(createdAt, "createdAt");
        DomainPreconditions.requireNonNull(updatedAt, "updatedAt");
    }
}
