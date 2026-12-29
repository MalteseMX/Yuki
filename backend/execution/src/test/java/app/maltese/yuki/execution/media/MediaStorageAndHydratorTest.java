package app.maltese.yuki.execution.media;

import app.maltese.yuki.domain.media.MediaAsset;
import app.maltese.yuki.domain.media.MediaAssetRepository;
import app.maltese.yuki.domain.media.MediaStoragePort;
import app.maltese.yuki.domain.media.MediaUploadStatus;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MediaStorageAndHydratorTest {

    @Test
    void s3PresignerGeneratesSigV4PathStyleUrlsUsingPublicEndpointWithoutHostHeader() {
        try (S3MediaStorage storage = new S3MediaStorage(
                "http://rustfs-internal:9000",
                "https://files.yuki.example.com",
                "us-east-1",
                "rustfsadmin",
                "rustfsadmin",
                "yuki-data")) {
            MediaStoragePort.PresignedRequest part = storage.presignUploadPart(
                    "media/u1/a1/photo.png", "upload-xyz", 2, Duration.ofMinutes(10));
            assertThat(part.url())
                    .startsWith("https://files.yuki.example.com/yuki-data/media/u1/a1/photo.png")
                    .contains("partNumber=2")
                    .contains("uploadId=upload-xyz")
                    .contains("X-Amz-Signature=");
            assertThat(part.headers().keySet())
                    .noneMatch(h -> "host".equalsIgnoreCase(h));

            String downloadUrl = storage.presignGetObject(
                    "media/u1/a1/photo.png", "photo.png", "image/png", Duration.ofMinutes(15));
            assertThat(downloadUrl)
                    .startsWith("https://files.yuki.example.com/yuki-data/media/u1/a1/photo.png")
                    .contains("X-Amz-Signature=")
                    .contains("X-Amz-Expires=900");
        }
    }

    @Test
    void storageMediaHydratorConvertsUploadedImagesAndSkipsNonImagesOrPending() {
        UUID userId = UUID.randomUUID();
        UUID imgId = UUID.randomUUID();
        UUID pdfId = UUID.randomUUID();
        UUID pendingId = UUID.randomUUID();

        InMemoryMediaStorage storage = new InMemoryMediaStorage();
        String key = "media/" + userId + "/" + imgId + "/cat.png";
        String uploadId = storage.initiateMultipartUpload(key, "image/png");
        byte[] part1 = "PNG-HEADER-".getBytes(StandardCharsets.UTF_8);
        byte[] part2 = "IMAGE-BODY".getBytes(StandardCharsets.UTF_8);
        storage.putPartBytes(uploadId, 1, part1);
        storage.putPartBytes(uploadId, 2, part2);
        List<MediaStoragePort.UploadedPart> listed = storage.listUploadedParts(key, uploadId);
        assertThat(listed).hasSize(2);
        storage.completeMultipartUpload(key, uploadId, listed);

        MediaAssetRepository repo = mock(MediaAssetRepository.class);
        when(repo.findById(userId, imgId)).thenReturn(Optional.of(new MediaAsset(
                imgId, userId, key, "", "", 5 * 1024 * 1024, "image/png", "cat.png",
                part1.length + part2.length, null, null, "", MediaUploadStatus.UPLOADED, Instant.now())));
        when(repo.findById(userId, pdfId)).thenReturn(Optional.of(new MediaAsset(
                pdfId, userId, "media/pdf", "", "", 5 * 1024 * 1024, "application/pdf", "doc.pdf",
                100L, null, null, "", MediaUploadStatus.UPLOADED, Instant.now())));
        when(repo.findById(userId, pendingId)).thenReturn(Optional.of(new MediaAsset(
                pendingId, userId, "media/pending", "", "u-1", 5 * 1024 * 1024, "image/jpeg", "p.jpg",
                100L, null, null, "", MediaUploadStatus.PENDING, Instant.now())));

        StorageMediaHydrator hydrator = new StorageMediaHydrator(repo, storage);

        String expectedB64 = Base64.getEncoder().encodeToString("PNG-HEADER-IMAGE-BODY".getBytes(StandardCharsets.UTF_8));
        assertThat(hydrator.hydrateImageAsDataUri(userId, imgId))
                .contains("data:image/png;base64," + expectedB64);
        assertThat(hydrator.hydrateImageAsDataUri(userId, pdfId)).isEmpty();
        assertThat(hydrator.hydrateImageAsDataUri(userId, pendingId)).isEmpty();

        // Unified hydrate supports PDFs and falls back to EphemeralMediaStore
        var ephemeral = app.maltese.yuki.domain.media.EphemeralMediaStore.inMemory(16);
        byte[] pdfBytes = "%PDF-1.7 sample".getBytes(StandardCharsets.UTF_8);
        UUID ephPdfId = ephemeral.store(userId, "application/pdf", "report.pdf", pdfBytes);
        StorageMediaHydrator unifiedHydrator = new StorageMediaHydrator(repo, storage, ephemeral);
        var hydratedPdf = unifiedHydrator.hydrate(userId, ephPdfId);
        assertThat(hydratedPdf).isPresent();
        assertThat(hydratedPdf.get().mimeType()).isEqualTo("application/pdf");
        assertThat(hydratedPdf.get().filename()).isEqualTo("report.pdf");
        assertThat(hydratedPdf.get().dataUri()).startsWith("data:application/pdf;base64,");
        assertThat(unifiedHydrator.hydrate(UUID.randomUUID(), ephPdfId)).isEmpty();
    }
}
