package app.maltese.yuki.api.media;

import app.maltese.yuki.common.id.UuidV7;
import app.maltese.yuki.api.error.ApiException;
import app.maltese.yuki.api.error.ErrorCode;
import app.maltese.yuki.domain.media.MediaAsset;
import app.maltese.yuki.domain.media.MediaAssetRepository;
import app.maltese.yuki.domain.media.MediaStoragePort;
import app.maltese.yuki.domain.media.MediaUploadStatus;
import app.maltese.yuki.domain.media.NewMediaAsset;
import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class MediaService {

    public static final long MAX_UPLOAD_BYTES = 2L * 1024L * 1024L * 1024L; // 2 GiB
    public static final int DEFAULT_PART_BYTES = 5 * 1024 * 1024; // 5 MiB (S3 multipart minimum)
    public static final int MAX_PART_BYTES = 16 * 1024 * 1024; // 16 MiB (client upper bound)
    public static final int MAX_S3_PARTS = 10_000;

    public record MediaAssetView(
            UUID id,
            String mimeType,
            String filename,
            long sizeBytes,
            String uploadStatus
    ) {
        public static MediaAssetView from(MediaAsset a) {
            return new MediaAssetView(
                    a.id(),
                    a.mimeType(),
                    a.filename(),
                    a.sizeBytes(),
                    a.uploadStatus().wireValue());
        }
    }

    public record UploadSessionView(MediaAssetView asset, int partBytes) {
    }

    public record SignedPartView(String url, Map<String, String> headers) {
    }

    public record MediaDownloadUrlsView(
            UUID assetId,
            String url,
            String thumbnailUrl,
            Instant expiresAt
    ) {
    }

    private final MediaAssetRepository repository;
    private final MediaStoragePort storage;
    private final int partBytes;
    private final Duration uploadPartTtl;
    private final Duration downloadTtl;
    private final Clock clock;

    public MediaService(
            MediaAssetRepository repository,
            MediaStoragePort storage,
            int partBytes,
            Duration uploadPartTtl,
            Duration downloadTtl,
            Clock clock) {
        this.repository = DomainPreconditions.requireNonNull(repository, "repository");
        this.storage = DomainPreconditions.requireNonNull(storage, "storage");
        this.partBytes = clampPartBytes(partBytes);
        this.uploadPartTtl = (uploadPartTtl == null || uploadPartTtl.isZero() || uploadPartTtl.isNegative())
                ? Duration.ofMinutes(15)
                : uploadPartTtl;
        this.downloadTtl = (downloadTtl == null || downloadTtl.isZero() || downloadTtl.isNegative())
                ? Duration.ofMinutes(15)
                : downloadTtl;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    public UploadSessionView initUpload(UUID userId, String filename, String mimeType, long sizeBytes) {
        DomainPreconditions.requireNonNull(userId, "userId");
        if (sizeBytes <= 0) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "file sizeBytes must be positive");
        }
        if (sizeBytes > MAX_UPLOAD_BYTES) {
            throw new ApiException(ErrorCode.PAYLOAD_TOO_LARGE, "file exceeds 2 GiB maximum upload size");
        }
        String cleanFilename = sanitizeFilename(filename);
        String cleanMime = (mimeType == null || mimeType.isBlank()) ? "application/octet-stream" : mimeType.trim();

        int effectivePartBytes = partBytes;
        long totalParts = (sizeBytes + effectivePartBytes - 1L) / effectivePartBytes;
        if (totalParts > MAX_S3_PARTS) {
            throw new ApiException(ErrorCode.PAYLOAD_TOO_LARGE, "file requires too many multipart segments");
        }

        UUID assetId = UuidV7.next();
        String storageKey = "media/" + userId + "/" + assetId + "/" + cleanFilename;
        String uploadId = storage.initiateMultipartUpload(storageKey, cleanMime);

        try {
            MediaAsset saved = repository.create(new NewMediaAsset(
                    assetId, userId, storageKey, uploadId, effectivePartBytes, cleanMime, cleanFilename, sizeBytes));
            return new UploadSessionView(MediaAssetView.from(saved), saved.partBytes());
        } catch (RuntimeException ex) {
            storage.abortMultipartUpload(storageKey, uploadId);
            throw ex;
        }
    }

    public SignedPartView presignPart(UUID userId, UUID assetId, int partNumber) {
        MediaAsset asset = requireOwned(userId, assetId);
        if (asset.uploadStatus() != MediaUploadStatus.PENDING || asset.uploadId().isBlank()) {
            throw new ApiException(ErrorCode.CONFLICT, "upload session is not active");
        }
        int totalParts = asset.totalParts();
        if (partNumber < 1 || partNumber > totalParts) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR,
                    "partNumber must be between 1 and " + totalParts);
        }
        MediaStoragePort.PresignedRequest signed = storage.presignUploadPart(
                asset.storageKey(), asset.uploadId(), partNumber, uploadPartTtl);
        return new SignedPartView(signed.url(), signed.headers());
    }

    public MediaAssetView completeUpload(UUID userId, UUID assetId) {
        MediaAsset asset = requireOwned(userId, assetId);
        if (asset.uploadStatus() == MediaUploadStatus.UPLOADED) {
            return MediaAssetView.from(asset);
        }
        if (asset.uploadStatus() != MediaUploadStatus.PENDING || asset.uploadId().isBlank()) {
            throw new ApiException(ErrorCode.CONFLICT, "upload session cannot be completed");
        }

        List<MediaStoragePort.UploadedPart> parts = storage.listUploadedParts(asset.storageKey(), asset.uploadId());
        int expectedParts = asset.totalParts();
        if (parts.size() != expectedParts) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR,
                    "incomplete upload: expected " + expectedParts + " parts, found " + parts.size());
        }
        long uploadedBytes = 0L;
        for (int i = 0; i < expectedParts; i++) {
            MediaStoragePort.UploadedPart part = parts.get(i);
            if (part.partNumber() != i + 1) {
                throw new ApiException(ErrorCode.VALIDATION_ERROR, "missing upload part " + (i + 1));
            }
            uploadedBytes += part.sizeBytes();
        }
        if (uploadedBytes != asset.sizeBytes()) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR,
                    "uploaded size mismatch: expected " + asset.sizeBytes() + " bytes, got " + uploadedBytes);
        }

        storage.completeMultipartUpload(asset.storageKey(), asset.uploadId(), parts);
        MediaAsset completed = repository.markUploaded(userId, assetId, uploadedBytes, "")
                .orElseThrow(() -> new ApiException(ErrorCode.CONFLICT, "upload state changed concurrently"));
        return MediaAssetView.from(completed);
    }

    public void abortUpload(UUID userId, UUID assetId) {
        repository.findById(userId, assetId).ifPresent(asset -> {
            if (asset.uploadStatus() == MediaUploadStatus.PENDING) {
                storage.abortMultipartUpload(asset.storageKey(), asset.uploadId());
                repository.markFailed(userId, assetId);
            }
        });
    }

    public MediaDownloadUrlsView getDownloadUrls(UUID userId, UUID assetId) {
        MediaAsset asset = requireOwned(userId, assetId);
        if (asset.uploadStatus() != MediaUploadStatus.UPLOADED) {
            throw new ApiException(ErrorCode.CONFLICT, "media asset is not ready for download");
        }
        String url = storage.presignGetObject(asset.storageKey(), asset.filename(), asset.mimeType(), downloadTtl);
        String thumbUrl = asset.thumbnailKey().isBlank()
                ? null
                : storage.presignGetObject(asset.thumbnailKey(), "thumb-" + asset.filename(), "image/jpeg", downloadTtl);
        Instant expiresAt = clock.instant().plus(downloadTtl);
        return new MediaDownloadUrlsView(asset.id(), url, thumbUrl, expiresAt);
    }

    private MediaAsset requireOwned(UUID userId, UUID assetId) {
        return repository.findById(userId, assetId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "media asset not found"));
    }

    private static int clampPartBytes(int raw) {
        if (raw <= 0) {
            return DEFAULT_PART_BYTES;
        }
        return Math.min(MAX_PART_BYTES, raw);
    }

    private static String sanitizeFilename(String filename) {
        if (filename == null || filename.isBlank()) {
            return "file";
        }
        String base = filename.trim();
        int slash = Math.max(base.lastIndexOf('/'), base.lastIndexOf('\\'));
        if (slash >= 0) {
            base = base.substring(slash + 1);
        }
        String cleaned = base.replaceAll("[^a-zA-Z0-9._\\-\\u4e00-\\u9fa5]", "_");
        if (cleaned.isBlank() || ".".equals(cleaned) || "..".equals(cleaned)) {
            return "file";
        }
        return cleaned.length() <= 180 ? cleaned : cleaned.substring(cleaned.length() - 180);
    }
}
