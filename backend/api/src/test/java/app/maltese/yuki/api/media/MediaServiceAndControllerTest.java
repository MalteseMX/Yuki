package app.maltese.yuki.api.media;

import app.maltese.yuki.api.auth.AuthPrincipal;
import app.maltese.yuki.api.auth.AuthService;
import app.maltese.yuki.api.error.ApiException;
import app.maltese.yuki.api.error.ErrorCode;
import app.maltese.yuki.domain.media.MediaAsset;
import app.maltese.yuki.domain.media.MediaAssetRepository;
import app.maltese.yuki.domain.media.MediaUploadStatus;
import app.maltese.yuki.domain.media.NewMediaAsset;
import app.maltese.yuki.execution.media.InMemoryMediaStorage;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MediaServiceAndControllerTest {

    @Test
    void multipartPresignedUploadCompleteDownloadAndAbortWorkEndToEnd() {
        UUID userId = UUID.randomUUID();
        UUID otherUser = UUID.randomUUID();
        Instant fixedNow = Instant.parse("2026-12-16T12:00:00Z");
        Clock clock = Clock.fixed(fixedNow, ZoneOffset.UTC);

        InMemoryRepo repo = new InMemoryRepo();
        InMemoryMediaStorage storage = new InMemoryMediaStorage();
        // Use small partBytes (10 bytes) to exercise multi-part flow cleanly.
        MediaService service = new MediaService(
                repo, storage, 10, Duration.ofMinutes(10), Duration.ofMinutes(15), clock);

        AuthService auth = mock(AuthService.class);
        when(auth.authenticateBearer("Bearer u1"))
                .thenReturn(new AuthPrincipal(userId, UUID.randomUUID(), "u1@yuki.dev", false, "user"));
        when(auth.authenticateBearer("Bearer u2"))
                .thenReturn(new AuthPrincipal(otherUser, UUID.randomUUID(), "u2@yuki.dev", false, "user"));
        MediaController controller = new MediaController(auth, service);

        // 1. Oversized file (> 2 GiB) -> 413 PAYLOAD_TOO_LARGE
        assertThatThrownBy(() -> controller.initUpload("Bearer u1",
                new MediaController.InitUploadRequest("huge.bin", "application/octet-stream", MediaService.MAX_UPLOAD_BYTES + 1)))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).code())
                .isEqualTo(ErrorCode.PAYLOAD_TOO_LARGE);

        // 2. Init 16-byte upload -> 2 parts (10 + 6 bytes)
        byte[] p1 = "0123456789".getBytes(StandardCharsets.UTF_8);
        byte[] p2 = "abcdef".getBytes(StandardCharsets.UTF_8);
        MediaService.UploadSessionView session = controller.initUpload("Bearer u1",
                new MediaController.InitUploadRequest("avatar.png", "image/png", 16L));
        assertThat(session.partBytes()).isEqualTo(10);
        assertThat(session.asset().uploadStatus()).isEqualTo("pending");
        UUID assetId = session.asset().id();

        // Out-of-range part number -> 400 VALIDATION_ERROR
        assertThatThrownBy(() -> controller.presignPart("Bearer u1", assetId, 3))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).code())
                .isEqualTo(ErrorCode.VALIDATION_ERROR);

        // Another user cannot presign or access -> 404 NOT_FOUND
        assertThatThrownBy(() -> controller.presignPart("Bearer u2", assetId, 1))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).code())
                .isEqualTo(ErrorCode.NOT_FOUND);

        // Presign parts 1 and 2 and simulate client PUT to S3
        MediaService.SignedPartView signed1 = controller.presignPart("Bearer u1", assetId, 1);
        MediaService.SignedPartView signed2 = controller.presignPart("Bearer u1", assetId, 2);
        assertThat(signed1.url()).contains("partNumber=1");
        assertThat(signed2.url()).contains("partNumber=2");

        String uploadId = repo.findById(userId, assetId).orElseThrow().uploadId();
        storage.putPartBytes(uploadId, 1, p1);

        // Completing with missing part 2 -> 400 VALIDATION_ERROR
        assertThatThrownBy(() -> controller.completeUpload("Bearer u1", assetId))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).code())
                .isEqualTo(ErrorCode.VALIDATION_ERROR);

        // Downloading before completion -> 409 CONFLICT
        assertThatThrownBy(() -> controller.getDownloadUrl("Bearer u1", assetId))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).code())
                .isEqualTo(ErrorCode.CONFLICT);

        // Upload part 2 and complete
        storage.putPartBytes(uploadId, 2, p2);
        MediaService.MediaAssetView completed = controller.completeUpload("Bearer u1", assetId);
        assertThat(completed.uploadStatus()).isEqualTo("uploaded");
        assertThat(completed.sizeBytes()).isEqualTo(16L);

        // Idempotent retry on complete returns same uploaded asset
        assertThat(controller.completeUpload("Bearer u1", assetId).uploadStatus()).isEqualTo("uploaded");

        // Download presigned URL succeeds and carries 15-minute expiry
        MediaService.MediaDownloadUrlsView dl = controller.getDownloadUrl("Bearer u1", assetId);
        assertThat(dl.assetId()).isEqualTo(assetId);
        assertThat(dl.url()).contains("X-Amz-Expires=900");
        assertThat(dl.expiresAt()).isEqualTo(fixedNow.plus(Duration.ofMinutes(15)));

        // Abort flow marks pending upload as failed
        MediaService.UploadSessionView abortedSession = controller.initUpload("Bearer u1",
                new MediaController.InitUploadRequest("cancel.txt", "text/plain", 5L));
        controller.abortUpload("Bearer u1", abortedSession.asset().id());
        assertThat(repo.findById(userId, abortedSession.asset().id()).orElseThrow().uploadStatus())
                .isEqualTo(MediaUploadStatus.FAILED);
    }

    private static final class InMemoryRepo implements MediaAssetRepository {
        private final Map<UUID, MediaAsset> map = new ConcurrentHashMap<>();

        @Override
        public MediaAsset create(NewMediaAsset a) {
            MediaAsset saved = new MediaAsset(
                    a.id(), a.userId(), a.storageKey(), "", a.uploadId(), a.partBytes(),
                    a.mimeType(), a.filename(), a.sizeBytes(), null, null, "",
                    MediaUploadStatus.PENDING, Instant.now());
            map.put(a.id(), saved);
            return saved;
        }

        @Override
        public Optional<MediaAsset> findById(UUID userId, UUID assetId) {
            MediaAsset found = map.get(assetId);
            return (found != null && found.userId().equals(userId)) ? Optional.of(found) : Optional.empty();
        }

        @Override
        public Optional<MediaAsset> markUploaded(UUID userId, UUID assetId, long actualSizeBytes, String sha256) {
            MediaAsset cur = map.get(assetId);
            if (cur == null || !cur.userId().equals(userId) || cur.uploadStatus() != MediaUploadStatus.PENDING) {
                return Optional.empty();
            }
            MediaAsset next = new MediaAsset(
                    cur.id(), cur.userId(), cur.storageKey(), cur.thumbnailKey(), "", cur.partBytes(),
                    cur.mimeType(), cur.filename(), actualSizeBytes, cur.width(), cur.height(), sha256,
                    MediaUploadStatus.UPLOADED, cur.createdAt());
            map.put(assetId, next);
            return Optional.of(next);
        }

        @Override
        public Optional<MediaAsset> markFailed(UUID userId, UUID assetId) {
            MediaAsset cur = map.get(assetId);
            if (cur == null || !cur.userId().equals(userId) || cur.uploadStatus() != MediaUploadStatus.PENDING) {
                return Optional.empty();
            }
            MediaAsset next = new MediaAsset(
                    cur.id(), cur.userId(), cur.storageKey(), cur.thumbnailKey(), "", cur.partBytes(),
                    cur.mimeType(), cur.filename(), cur.sizeBytes(), cur.width(), cur.height(), cur.sha256(),
                    MediaUploadStatus.FAILED, cur.createdAt());
            map.put(assetId, next);
            return Optional.of(next);
        }
    }
}
