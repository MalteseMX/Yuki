package app.maltese.yuki.domain.browser;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface BrowserTakeoverRepository {

    BrowserTakeover create(NewBrowserTakeover takeover);

    Optional<BrowserTakeover> findById(UUID userId, UUID takeoverId);

    Optional<BrowserTakeover> findLatestPending(UUID userId, UUID assistantId);

    Optional<BrowserTakeover> resolve(
            UUID userId,
            UUID takeoverId,
            BrowserTakeoverStatus status,
            String resolutionNote,
            Instant resolvedAt);
}
