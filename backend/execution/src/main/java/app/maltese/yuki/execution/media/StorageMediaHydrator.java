package app.maltese.yuki.execution.media;

import app.maltese.yuki.domain.agent.HydratedMedia;
import app.maltese.yuki.domain.agent.MediaHydrator;
import app.maltese.yuki.domain.media.EphemeralMediaStore;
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
 * Hydrates persisted {@code media_assets} (images, PDFs, audio) from RustFS/S3 and short-lived
 * {@link EphemeralMediaStore} artifacts (browser screenshots, workspace files) into Base64
 * {@code data:{mimeType};base64,...} URIs right before LLM inference.
 */
public final class StorageMediaHydrator implements MediaHydrator {

    private static final Logger log = LoggerFactory.getLogger(StorageMediaHydrator.class);
    public static final long MAX_HYDRATE_BYTES = 10L * 1024L * 1024L;

    private final MediaAssetRepository repository;
    private final MediaStoragePort storage;
    private final EphemeralMediaStore ephemeralMediaStore;

    public StorageMediaHydrator(MediaAssetRepository repository, MediaStoragePort storage) {
        this(repository, storage, EphemeralMediaStore.noop());
    }

    public StorageMediaHydrator(
            MediaAssetRepository repository,
            MediaStoragePort storage,
            EphemeralMediaStore ephemeralMediaStore) {
        this.repository = DomainPreconditions.requireNonNull(repository, "repository");
        this.storage = DomainPreconditions.requireNonNull(storage, "storage");
        this.ephemeralMediaStore = ephemeralMediaStore == null ? EphemeralMediaStore.noop() : ephemeralMediaStore;
    }

    @Override
    public Optional<String> hydrateImageAsDataUri(UUID userId, UUID assetId) {
        return hydrate(userId, assetId)
                .filter(HydratedMedia::isImage)
                .map(HydratedMedia::dataUri);
    }

    @Override
    public Optional<HydratedMedia> hydrate(UUID userId, UUID assetId) {
        if (userId == null || assetId == null) {
            return Optional.empty();
        }
        Optional<MediaAsset> assetOpt = repository.findById(userId, assetId);
        if (assetOpt.isPresent()) {
            return hydratePersistent(assetId, assetOpt.get());
        }
        return hydrateEphemeral(userId, assetId);
    }

    private Optional<HydratedMedia> hydratePersistent(UUID assetId, MediaAsset asset) {
        if (asset.uploadStatus() != MediaUploadStatus.UPLOADED) {
            log.debug("Skipping media hydration for asset {} with status {}", assetId, asset.uploadStatus());
            return Optional.empty();
        }
        String mime = normalizeMime(asset.mimeType());
        if (!isSupportedMultimodalMime(mime)) {
            log.debug("Skipping media hydration for unsupported asset {} ({})", assetId, mime);
            return Optional.empty();
        }
        if (asset.sizeBytes() <= 0 || asset.sizeBytes() > MAX_HYDRATE_BYTES) {
            log.warn("Skipping media hydration for oversized asset {} ({} bytes)", assetId, asset.sizeBytes());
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
        String dataUri = "data:" + mime + ";base64," + Base64.getEncoder().encodeToString(bytes);
        return Optional.of(new HydratedMedia(mime, asset.filename(), dataUri));
    }

    private Optional<HydratedMedia> hydrateEphemeral(UUID userId, UUID mediaId) {
        Optional<EphemeralMediaStore.StoredMedia> storedOpt = ephemeralMediaStore.load(userId, mediaId);
        if (storedOpt.isEmpty()) {
            return Optional.empty();
        }
        EphemeralMediaStore.StoredMedia stored = storedOpt.get();
        String mime = normalizeMime(stored.mimeType());
        if (!isSupportedMultimodalMime(mime)) {
            return Optional.empty();
        }
        byte[] bytes = stored.bytes();
        if (bytes.length == 0 || bytes.length > MAX_HYDRATE_BYTES) {
            return Optional.empty();
        }
        String dataUri = "data:" + mime + ";base64," + Base64.getEncoder().encodeToString(bytes);
        return Optional.of(new HydratedMedia(mime, stored.filename(), dataUri));
    }

    public static boolean isSupportedMultimodalMime(String mimeType) {
        String mime = normalizeMime(mimeType);
        return mime.startsWith("image/")
                || mime.startsWith("audio/")
                || "application/pdf".equals(mime);
    }

    private static String normalizeMime(String mimeType) {
        return mimeType == null ? "" : mimeType.trim().toLowerCase(Locale.ROOT);
    }
}
