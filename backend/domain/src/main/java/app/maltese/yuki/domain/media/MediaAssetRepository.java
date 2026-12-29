package app.maltese.yuki.domain.media;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface MediaAssetRepository {

    MediaAsset create(NewMediaAsset asset);

    Optional<MediaAsset> findById(UUID userId, UUID assetId);

    Optional<MediaAsset> markUploaded(UUID userId, UUID assetId, long actualSizeBytes, String sha256);

    Optional<MediaAsset> markFailed(UUID userId, UUID assetId);

    default List<MediaAsset> listStalePending(Instant createdBefore, int limit) {
        return List.of();
    }
}
