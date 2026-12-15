package app.maltese.yuki.domain.desktop;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Persistence contract for per-assistant {@link DesktopSandbox} rows.
 */
public interface DesktopSandboxRepository {

    Optional<DesktopSandbox> findByAssistantId(UUID userId, UUID assistantId);

    Optional<DesktopSandbox> findByAssistantId(UUID assistantId);

    /**
     * Atomically inserts or updates the sandbox record keyed by unique {@code assistant_id}.
     */
    DesktopSandbox upsert(DesktopSandbox sandbox);

    Optional<DesktopSandbox> updateLifecycle(
            UUID assistantId,
            DesktopStatus status,
            String errorMessage,
            Instant lastStartedAt,
            Instant pausedAt,
            Instant lastBackupAt);

    /**
     * Lists running sandboxes whose {@code last_started_at} is older than {@code cutoff} for idle auto-pause.
     */
    List<DesktopSandbox> listRunningStartedBefore(Instant cutoff, int limit);
}
