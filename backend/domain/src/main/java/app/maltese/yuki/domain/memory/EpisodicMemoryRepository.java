package app.maltese.yuki.domain.memory;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface EpisodicMemoryRepository {

    EpisodicMemory create(NewEpisodicMemory memory);

    Optional<EpisodicMemory> findById(UUID userId, UUID memoryId);

    List<EpisodicMemory> listActive(UUID userId, UUID assistantId, int limit);

    List<String> listTopTags(UUID userId, UUID assistantId, int limit);

    List<EpisodicMemory> searchActiveByText(UUID userId, UUID assistantId, String query, int limit);

    boolean invalidate(UUID userId, UUID memoryId);

    /**
     * Runs {@code action} inside a PostgreSQL transaction protected by a per-assistant advisory lock
     * ({@code pg_advisory_xact_lock}) so concurrent Curator runs cannot overwrite conflicting facts.
     */
    void withAssistantAdvisoryLock(UUID assistantId, Runnable action);
}
