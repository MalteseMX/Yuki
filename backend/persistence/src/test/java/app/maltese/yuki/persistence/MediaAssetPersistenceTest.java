package app.maltese.yuki.persistence;

import app.maltese.yuki.domain.account.NewUserAccount;
import app.maltese.yuki.domain.account.UserAccount;
import app.maltese.yuki.domain.media.MediaAsset;
import app.maltese.yuki.domain.media.MediaUploadStatus;
import app.maltese.yuki.domain.media.NewMediaAsset;
import app.maltese.yuki.domain.shared.RawJson;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class MediaAssetPersistenceTest {

    private static PostgresTestContainerSupport.IsolatedDatabase db;

    @BeforeAll
    static void setUp() {
        db = PostgresTestContainerSupport.openIsolatedDatabase("media_assets");
    }

    @AfterAll
    static void tearDown() {
        if (db != null) {
            db.close();
        }
    }

    @Test
    void tracksMultipartUploadLifecycleAndEnforcesUserIsolation() {
        JooqUserAccountRepository users = new JooqUserAccountRepository(db.dsl());
        JooqMediaAssetRepository media = new JooqMediaAssetRepository(db.dsl());

        UserAccount owner = users.create(new NewUserAccount(
                "media-owner@example.com", "mediaowner", "hash", "Owner", "", RawJson.EMPTY_OBJECT));
        UserAccount other = users.create(new NewUserAccount(
                "media-other@example.com", "mediaother", "hash", "Other", "", RawJson.EMPTY_OBJECT));

        UUID assetId = UUID.randomUUID();
        MediaAsset created = media.create(new NewMediaAsset(
                assetId, owner.id(), "media/" + owner.id() + "/" + assetId + "/photo.png",
                "upload-123", 5 * 1024 * 1024, "image/png", "photo.png", 12_345L));
        assertThat(created.uploadStatus()).isEqualTo(MediaUploadStatus.PENDING);
        assertThat(created.uploadId()).isEqualTo("upload-123");
        assertThat(created.partBytes()).isEqualTo(5 * 1024 * 1024);

        assertThat(media.findById(other.id(), assetId)).isEmpty();
        assertThat(media.markUploaded(other.id(), assetId, 12_345L, "")).isEmpty();

        MediaAsset uploaded = media.markUploaded(owner.id(), assetId, 12_345L, "sha256-abc").orElseThrow();
        assertThat(uploaded.uploadStatus()).isEqualTo(MediaUploadStatus.UPLOADED);
        assertThat(uploaded.uploadId()).isEmpty();
        assertThat(uploaded.sha256()).isEqualTo("sha256-abc");
        assertThat(media.markFailed(owner.id(), assetId)).isEmpty();

        UUID abortedId = UUID.randomUUID();
        media.create(new NewMediaAsset(
                abortedId, owner.id(), "media/" + owner.id() + "/" + abortedId + "/doc.pdf",
                "upload-456", 5 * 1024 * 1024, "application/pdf", "doc.pdf", 1024L));
        MediaAsset failed = media.markFailed(owner.id(), abortedId).orElseThrow();
        assertThat(failed.uploadStatus()).isEqualTo(MediaUploadStatus.FAILED);
    }
}
