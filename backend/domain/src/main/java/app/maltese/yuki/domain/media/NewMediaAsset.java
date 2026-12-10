package app.maltese.yuki.domain.media;

import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.util.UUID;

public record NewMediaAsset(
        UUID id,
        UUID userId,
        String storageKey,
        String uploadId,
        int partBytes,
        String mimeType,
        String filename,
        long sizeBytes
) {

    public NewMediaAsset {
        DomainPreconditions.requireNonNull(id, "id");
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonBlank(storageKey, "storageKey");
        uploadId = uploadId == null ? "" : uploadId;
        DomainPreconditions.requirePositive(partBytes, "partBytes");
        DomainPreconditions.requireNonBlank(mimeType, "mimeType");
        DomainPreconditions.requireNonBlank(filename, "filename");
        DomainPreconditions.requirePositive(sizeBytes, "sizeBytes");
    }
}
