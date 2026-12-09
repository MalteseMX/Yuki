package app.maltese.yuki.domain.agent;

import java.util.Optional;
import java.util.UUID;

/**
 * Port implemented by {@code memory} to supply per-assistant L1 Core Memory baselines
 * and incremental revision deltas.
 */
@FunctionalInterface
public interface CoreMemoryDeltaProvider {

    Optional<CoreMemoryDelta> loadDelta(UUID userId, UUID assistantId, long sinceRev);

    static CoreMemoryDeltaProvider empty() {
        return (userId, assistantId, sinceRev) -> Optional.empty();
    }
}
