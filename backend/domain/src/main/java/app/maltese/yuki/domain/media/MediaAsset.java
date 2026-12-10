package app.maltese.yuki.domain.media;

import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.time.Instant;
import java.util.UUID;

public record MediaAsset(
        UUID id,
        UUID userId,
        String storageKey,
        String thumbnailKey,
        String uploadId,
        int partBytes,
        String mimeType,
        String filename,
        long sizeBytes,
        Integer width,
        Integer height,
        String sha256,
        MediaUploadStatus uploadStatus,
        Instant createdAt
) {

    public MediaAsset {
        DomainPreconditions.requireNonNull(id, "id");
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonBlank(storageKey, "storageKey");
        thumbnailKey = thumbnailKey == null ? "" : thumbnailKey;
        uploadId = uploadId == null ? "" : uploadId;
        DomainPreconditions.requirePositive(partBytes, "partBytes");
        DomainPreconditions.requireNonBlank(mimeType, "mimeType");
        DomainPreconditions.requireNonBlank(filename, "filename");
        DomainPreconditions.requireNonNegative(sizeBytes, "sizeBytes");
        sha256 = sha256 == null ? "" : sha256;
        DomainPreconditions.requireNonNull(uploadStatus, "uploadStatus");
        DomainPreconditions.requireNonNull(createdAt, "createdAt");
    }

    public int totalParts() {
        if (sizeBytes <= 0) {
            return 0;
        }
        return (int) ((sizeBytes + partBytes - 1L) / partBytes);
    }
}
