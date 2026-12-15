package app.maltese.yuki.worker.desktop;

import app.maltese.yuki.domain.desktop.DesktopProvider;
import app.maltese.yuki.domain.desktop.DesktopSandbox;
import app.maltese.yuki.domain.desktop.DesktopSandboxRepository;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * Periodically scans running cloud desktop sandboxes whose runtime lease has expired,
 * triggering workspace sync, DEK-encrypted Restic backup, E2B pause, and gateway eviction.
 */
public final class IdleDesktopReaper {

    private static final Logger log = LoggerFactory.getLogger(IdleDesktopReaper.class);

    private final DesktopSandboxRepository sandboxRepository;
    private final DesktopProvider desktopProvider;
    private final Duration maxIdleTimeout;
    private final int batchLimit;
    private final Clock clock;

    public IdleDesktopReaper(
            DesktopSandboxRepository sandboxRepository,
            DesktopProvider desktopProvider,
            Duration maxIdleTimeout,
            int batchLimit,
            Clock clock) {
        this.sandboxRepository = DomainPreconditions.requireNonNull(sandboxRepository, "sandboxRepository");
        this.desktopProvider = DomainPreconditions.requireNonNull(desktopProvider, "desktopProvider");
        this.maxIdleTimeout = (maxIdleTimeout == null || maxIdleTimeout.isZero() || maxIdleTimeout.isNegative())
                ? Duration.ofMinutes(15)
                : maxIdleTimeout;
        this.batchLimit = Math.max(1, batchLimit);
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    @Scheduled(fixedDelayString = "${yuki.desktop.reaper-interval-ms:60000}")
    public void reapExpiredDesktops() {
        if (!desktopProvider.isEnabled()) {
            return;
        }
        Instant cutoff = clock.instant().minus(maxIdleTimeout);
        List<DesktopSandbox> expired = sandboxRepository.listRunningStartedBefore(cutoff, batchLimit);
        for (DesktopSandbox sandbox : expired) {
            try {
                log.info("Auto-pausing expired cloud desktop sandbox={} assistant={} startedAt={}",
                        sandbox.id(), sandbox.assistantId(), sandbox.lastStartedAt());
                desktopProvider.pauseAndBackup(sandbox.userId(), sandbox.assistantId());
            } catch (RuntimeException ex) {
                log.warn("Failed to auto-pause expired desktop sandbox={} assistant={}: {}",
                        sandbox.id(), sandbox.assistantId(), ex.getMessage());
            }
        }
    }
}
