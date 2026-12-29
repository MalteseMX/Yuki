package app.maltese.yuki.domain.agent;

import java.util.Optional;
import java.util.UUID;

/**
 * Hydrates persisted {@code media_assets} or ephemeral inspection media references into Base64
 * {@code data:...} URIs right before sending an LLM request.
 */
@FunctionalInterface
public interface MediaHydrator {

    Optional<String> hydrateImageAsDataUri(UUID userId, UUID assetId);

    default Optional<HydratedMedia> hydrate(UUID userId, UUID assetId) {
        return hydrateImageAsDataUri(userId, assetId)
                .map(uri -> HydratedMedia.fromDataUri(uri, ""));
    }

    static MediaHydrator empty() {
        return (userId, assetId) -> Optional.empty();
    }
}
