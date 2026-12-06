package app.maltese.yuki.domain.agent;

import java.util.Optional;
import java.util.UUID;

/**
 * Hydrates persisted {@code media_assets} references into Base64 {@code data:image/...} URIs
 * right before sending an LLM request (Platform Invariant #4).
 */
@FunctionalInterface
public interface MediaHydrator {

    Optional<String> hydrateImageAsDataUri(UUID userId, UUID assetId);

    static MediaHydrator empty() {
        return (userId, assetId) -> Optional.empty();
    }
}
