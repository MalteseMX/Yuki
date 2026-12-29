package app.maltese.yuki.worker.media;

import app.maltese.yuki.domain.media.MediaAsset;
import app.maltese.yuki.domain.media.MediaAssetRepository;
import app.maltese.yuki.domain.media.MediaStoragePort;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * Periodic janitor aborting abandoned S3/RustFS multipart uploads stuck in {@code pending}
 * so incomplete large uploads never leak object-storage disk space.
 */
@Component
public final class StaleMediaUploadReaper {

    private static final Logger log = LoggerFactory.getLogger(StaleMediaUploadReaper.class);

    private final MediaAssetRepository mediaAssets;
    private final MediaStoragePort mediaStorage;
    private final Clock clock;
    private final Duration maxPendingAge;
    private final int batchSize;

    public StaleMediaUploadReaper(
            MediaAssetRepository mediaAssets,
            MediaStoragePort mediaStorage,
            Clock clock,
            @Value("${yuki.media.stale-upload-max-age-hours:24}") long maxAgeHours,
            @Value("${yuki.media.reaper-batch-size:100}") int batchSize) {
        this.mediaAssets = DomainPreconditions.requireNonNull(mediaAssets, "mediaAssets");
        this.mediaStorage = mediaStorage;
        this.clock = clock == null ? Clock.systemUTC() : clock;
        this.maxPendingAge = Duration.ofHours(Math.max(1L, maxAgeHours));
        this.batchSize = Math.max(1, Math.min(500, batchSize));
    }

    @Scheduled(fixedDelayString = "${yuki.media.reaper-interval-ms:3600000}")
    public int reapStalePendingUploads() {
        Instant cutoff = clock.instant().minus(maxPendingAge);
        List<MediaAsset> stale = mediaAssets.listStalePending(cutoff, batchSize);
        if (stale.isEmpty()) {
            return 0;
        }
        int reaped = 0;
        for (MediaAsset asset : stale) {
            try {
                if (mediaStorage != null && asset.uploadId() != null && !asset.uploadId().isBlank()) {
                    mediaStorage.abortMultipartUpload(asset.storageKey(), asset.uploadId());
                }
            } catch (RuntimeException ex) {
                log.warn("Failed to abort stale multipart upload asset={} key={}: {}",
                        asset.id(), asset.storageKey(), ex.getMessage());
            }
            if (mediaAssets.markFailed(asset.userId(), asset.id()).isPresent()) {
                reaped++;
            }
        }
        if (reaped > 0) {
            log.info("Reaped {} stale pending media uploads older than {}", reaped, maxPendingAge);
        }
        return reaped;
    }
}
