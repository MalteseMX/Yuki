package app.maltese.yuki.worker.media;

import app.maltese.yuki.domain.media.MediaAsset;
import app.maltese.yuki.domain.media.MediaAssetRepository;
import app.maltese.yuki.domain.media.MediaStoragePort;
import app.maltese.yuki.domain.media.MediaUploadStatus;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class StaleMediaUploadReaperTest {

    @Test
    void abortsStalePendingMultipartUploadsAndMarksAssetsFailed() {
        MediaAssetRepository repo = mock(MediaAssetRepository.class);
        MediaStoragePort storage = mock(MediaStoragePort.class);
        Clock clock = Clock.fixed(Instant.parse("2026-12-29T12:00:00Z"), ZoneOffset.UTC);

        UUID userId = UUID.randomUUID();
        UUID assetId = UUID.randomUUID();
        MediaAsset stale = new MediaAsset(
                assetId, userId, "media/u/a/big.mp4", "", "upload-123",
                5 * 1024 * 1024, "video/mp4", "big.mp4", 100_000_000L,
                null, null, "", MediaUploadStatus.PENDING,
                Instant.parse("2026-12-27T10:00:00Z"));
        MediaAsset failed = new MediaAsset(
                assetId, userId, "media/u/a/big.mp4", "", "",
                5 * 1024 * 1024, "video/mp4", "big.mp4", 100_000_000L,
                null, null, "", MediaUploadStatus.FAILED,
                Instant.parse("2026-12-27T10:00:00Z"));

        when(repo.listStalePending(eq(Instant.parse("2026-12-28T12:00:00Z")), eq(100)))
                .thenReturn(List.of(stale));
        when(repo.markFailed(userId, assetId)).thenReturn(Optional.of(failed));

        StaleMediaUploadReaper reaper = new StaleMediaUploadReaper(repo, storage, clock, 24, 100);
        int count = reaper.reapStalePendingUploads();

        assertThat(count).isEqualTo(1);
        verify(storage).abortMultipartUpload("media/u/a/big.mp4", "upload-123");
        verify(repo).markFailed(userId, assetId);
    }
}
