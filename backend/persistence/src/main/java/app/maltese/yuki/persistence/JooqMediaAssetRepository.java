package app.maltese.yuki.persistence;

import app.maltese.yuki.domain.media.MediaAsset;
import app.maltese.yuki.domain.media.MediaAssetRepository;
import app.maltese.yuki.domain.media.MediaUploadStatus;
import app.maltese.yuki.domain.media.NewMediaAsset;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.persistence.jooq.tables.records.MediaAssetsRecord;
import org.jooq.DSLContext;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static app.maltese.yuki.persistence.jooq.tables.MediaAssets.MEDIA_ASSETS;

public final class JooqMediaAssetRepository implements MediaAssetRepository {

    private final DSLContext dsl;

    public JooqMediaAssetRepository(DSLContext dsl) {
        this.dsl = DomainPreconditions.requireNonNull(dsl, "dsl");
    }

    @Override
    public MediaAsset create(NewMediaAsset asset) {
        DomainPreconditions.requireNonNull(asset, "asset");
        MediaAssetsRecord record = dsl.insertInto(MEDIA_ASSETS)
                .set(MEDIA_ASSETS.ID, asset.id())
                .set(MEDIA_ASSETS.USER_ID, asset.userId())
                .set(MEDIA_ASSETS.STORAGE_KEY, asset.storageKey())
                .set(MEDIA_ASSETS.UPLOAD_ID, asset.uploadId())
                .set(MEDIA_ASSETS.PART_BYTES, asset.partBytes())
                .set(MEDIA_ASSETS.MIME_TYPE, asset.mimeType())
                .set(MEDIA_ASSETS.FILENAME, asset.filename())
                .set(MEDIA_ASSETS.SIZE_BYTES, asset.sizeBytes())
                .set(MEDIA_ASSETS.UPLOAD_STATUS, JooqSupport.wire(MediaUploadStatus.PENDING))
                .returning()
                .fetchSingle();
        return map(record);
    }

    @Override
    public Optional<MediaAsset> findById(UUID userId, UUID assetId) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assetId, "assetId");
        return dsl.selectFrom(MEDIA_ASSETS)
                .where(MEDIA_ASSETS.USER_ID.eq(userId).and(MEDIA_ASSETS.ID.eq(assetId)))
                .fetchOptional(JooqMediaAssetRepository::map);
    }

    @Override
    public Optional<MediaAsset> markUploaded(UUID userId, UUID assetId, long actualSizeBytes, String sha256) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assetId, "assetId");
        DomainPreconditions.requireNonNegative(actualSizeBytes, "actualSizeBytes");
        return dsl.update(MEDIA_ASSETS)
                .set(MEDIA_ASSETS.UPLOAD_STATUS, JooqSupport.wire(MediaUploadStatus.UPLOADED))
                .set(MEDIA_ASSETS.SIZE_BYTES, actualSizeBytes)
                .set(MEDIA_ASSETS.SHA256, sha256 == null ? "" : sha256)
                .set(MEDIA_ASSETS.UPLOAD_ID, "")
                .where(MEDIA_ASSETS.USER_ID.eq(userId)
                        .and(MEDIA_ASSETS.ID.eq(assetId))
                        .and(MEDIA_ASSETS.UPLOAD_STATUS.eq(JooqSupport.wire(MediaUploadStatus.PENDING))))
                .returning()
                .fetchOptional(JooqMediaAssetRepository::map);
    }

    @Override
    public Optional<MediaAsset> markFailed(UUID userId, UUID assetId) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assetId, "assetId");
        return dsl.update(MEDIA_ASSETS)
                .set(MEDIA_ASSETS.UPLOAD_STATUS, JooqSupport.wire(MediaUploadStatus.FAILED))
                .set(MEDIA_ASSETS.UPLOAD_ID, "")
                .where(MEDIA_ASSETS.USER_ID.eq(userId)
                        .and(MEDIA_ASSETS.ID.eq(assetId))
                        .and(MEDIA_ASSETS.UPLOAD_STATUS.eq(JooqSupport.wire(MediaUploadStatus.PENDING))))
                .returning()
                .fetchOptional(JooqMediaAssetRepository::map);
    }

    @Override
    public List<MediaAsset> listStalePending(Instant createdBefore, int limit) {
        DomainPreconditions.requireNonNull(createdBefore, "createdBefore");
        int bounded = Math.max(1, Math.min(500, limit));
        OffsetDateTime cutoff = OffsetDateTime.ofInstant(createdBefore, ZoneOffset.UTC);
        return dsl.selectFrom(MEDIA_ASSETS)
                .where(MEDIA_ASSETS.UPLOAD_STATUS.eq(JooqSupport.wire(MediaUploadStatus.PENDING))
                        .and(MEDIA_ASSETS.CREATED_AT.lt(cutoff)))
                .orderBy(MEDIA_ASSETS.CREATED_AT.asc())
                .limit(bounded)
                .fetch(JooqMediaAssetRepository::map);
    }

    private static MediaAsset map(MediaAssetsRecord r) {
        return new MediaAsset(
                r.getId(),
                r.getUserId(),
                r.getStorageKey(),
                r.getThumbnailKey(),
                r.getUploadId(),
                r.getPartBytes(),
                r.getMimeType(),
                r.getFilename(),
                r.getSizeBytes(),
                r.getWidth(),
                r.getHeight(),
                r.getSha256(),
                JooqSupport.wire(MediaUploadStatus.class, r.getUploadStatus()),
                JooqSupport.toInstant(r.getCreatedAt()));
    }
}
