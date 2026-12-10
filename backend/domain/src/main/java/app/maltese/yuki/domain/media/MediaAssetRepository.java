package app.maltese.yuki.domain.media;

import java.util.Optional;
import java.util.UUID;

public interface MediaAssetRepository {

    MediaAsset create(NewMediaAsset asset);

    Optional<MediaAsset> findById(UUID userId, UUID assetId);

    Optional<MediaAsset> markUploaded(UUID userId, UUID assetId, long actualSizeBytes, String sha256);

    Optional<MediaAsset> markFailed(UUID userId, UUID assetId);
}
