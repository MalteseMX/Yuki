package app.maltese.yuki.domain.browser;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Persistence contract for per-assistant {@link BrowserSandbox} rows.
 */
public interface BrowserSandboxRepository {

    Optional<BrowserSandbox> findByAssistantId(UUID userId, UUID assistantId);

    Optional<BrowserSandbox> findByAssistantId(UUID assistantId);

    /**
     * Atomically inserts or updates the sandbox record keyed by unique {@code assistant_id}.
     */
    BrowserSandbox upsert(BrowserSandbox sandbox);

    Optional<BrowserSandbox> updateLifecycle(
            UUID assistantId,
            BrowserStatus status,
            String errorMessage,
            Instant lastStartedAt,
            Instant pausedAt,
            Instant lastBackupAt);

    /**
     * Updates {@code last_active_at} for a running sandbox to extend its idle lease.
     */
    default void touchLastActive(UUID assistantId, Instant activeAt) {
        // optional for simple in-memory test stubs
    }

    /**
     * Lists running sandboxes whose {@code COALESCE(last_active_at, last_started_at)} is older than
     * {@code cutoff} for idle auto-pause.
     */
    List<BrowserSandbox> listRunningStartedBefore(Instant cutoff, int limit);
}
