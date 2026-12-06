package app.maltese.yuki.domain.agent;

import java.util.Optional;
import java.util.UUID;

/**
 * Port implemented by {@code memory} in Phase 5 to supply user-global L1 Core Memory baselines
 * and incremental revision deltas.
 */
@FunctionalInterface
public interface CoreMemoryDeltaProvider {

    Optional<CoreMemoryDelta> loadDelta(UUID userId, long sinceRev);

    static CoreMemoryDeltaProvider empty() {
        return (userId, sinceRev) -> Optional.empty();
    }
}
