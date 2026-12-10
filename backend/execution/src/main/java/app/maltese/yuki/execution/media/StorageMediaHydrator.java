package app.maltese.yuki.execution.media;

import app.maltese.yuki.domain.agent.MediaHydrator;
import app.maltese.yuki.domain.media.MediaAsset;
import app.maltese.yuki.domain.media.MediaAssetRepository;
import app.maltese.yuki.domain.media.MediaStoragePort;
import app.maltese.yuki.domain.media.MediaUploadStatus;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Base64;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/**
 * Hydrates persisted {@code media_assets} image references from RustFS/S3 into Base64
 * {@code data:{mimeType};base64,...} URIs right before LLM inference (enforcing user ownership,
 * {@code uploaded} status, image MIME check, and 10 MiB safety cap).
 */
public final class StorageMediaHydrator implements MediaHydrator {

    private static final Logger log = LoggerFactory.getLogger(StorageMediaHydrator.class);
    public static final long MAX_HYDRATE_BYTES = 10L * 1024L * 1024L;

    private final MediaAssetRepository repository;
    private final MediaStoragePort storage;

    public StorageMediaHydrator(MediaAssetRepository repository, MediaStoragePort storage) {
        this.repository = DomainPreconditions.requireNonNull(repository, "repository");
        this.storage = DomainPreconditions.requireNonNull(storage, "storage");
    }

    @Override
    public Optional<String> hydrateImageAsDataUri(UUID userId, UUID assetId) {
        if (userId == null || assetId == null) {
            return Optional.empty();
        }
        Optional<MediaAsset> assetOpt = repository.findById(userId, assetId);
        if (assetOpt.isEmpty()) {
            return Optional.empty();
        }
        MediaAsset asset = assetOpt.get();
        if (asset.uploadStatus() != MediaUploadStatus.UPLOADED) {
            log.debug("Skipping media hydration for asset {} with status {}", assetId, asset.uploadStatus());
            return Optional.empty();
        }
        String mime = asset.mimeType().trim().toLowerCase(Locale.ROOT);
        if (!mime.startsWith("image/")) {
            log.debug("Skipping media hydration for non-image asset {} ({})", assetId, mime);
            return Optional.empty();
        }
        if (asset.sizeBytes() <= 0 || asset.sizeBytes() > MAX_HYDRATE_BYTES) {
            log.warn("Skipping media hydration for oversized image asset {} ({} bytes)", assetId, asset.sizeBytes());
            return Optional.empty();
        }
        Optional<byte[]> bytesOpt = storage.getObject(asset.storageKey());
        if (bytesOpt.isEmpty()) {
            log.warn("Object missing in storage for media asset {} (key={})", assetId, asset.storageKey());
            return Optional.empty();
        }
        byte[] bytes = bytesOpt.get();
        if (bytes.length == 0 || bytes.length > MAX_HYDRATE_BYTES) {
            return Optional.empty();
        }
        return Optional.of("data:" + mime + ";base64," + Base64.getEncoder().encodeToString(bytes));
    }
}
