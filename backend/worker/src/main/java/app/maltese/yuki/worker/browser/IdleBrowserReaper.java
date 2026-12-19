package app.maltese.yuki.worker.browser;

import app.maltese.yuki.domain.browser.BrowserProvider;
import app.maltese.yuki.domain.browser.BrowserSandbox;
import app.maltese.yuki.domain.browser.BrowserSandboxRepository;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * Periodically scans running browser sandboxes whose runtime lease has expired,
 * triggering workspace sync, DEK-encrypted Restic backup, pause, and gateway eviction.
 */
public final class IdleBrowserReaper {

    private static final Logger log = LoggerFactory.getLogger(IdleBrowserReaper.class);

    private final BrowserSandboxRepository sandboxRepository;
    private final BrowserProvider browserProvider;
    private final Duration maxIdleTimeout;
    private final int batchLimit;
    private final Clock clock;

    public IdleBrowserReaper(
            BrowserSandboxRepository sandboxRepository,
            BrowserProvider browserProvider,
            Duration maxIdleTimeout,
            int batchLimit,
            Clock clock) {
        this.sandboxRepository = DomainPreconditions.requireNonNull(sandboxRepository, "sandboxRepository");
        this.browserProvider = DomainPreconditions.requireNonNull(browserProvider, "browserProvider");
        this.maxIdleTimeout = (maxIdleTimeout == null || maxIdleTimeout.isZero() || maxIdleTimeout.isNegative())
                ? Duration.ofMinutes(15)
                : maxIdleTimeout;
        this.batchLimit = Math.max(1, batchLimit);
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    @Scheduled(fixedDelayString = "${yuki.browser.reaper-interval-ms:60000}")
    public void reapExpiredBrowsers() {
        if (!browserProvider.isEnabled()) {
            return;
        }
        Instant cutoff = clock.instant().minus(maxIdleTimeout);
        List<BrowserSandbox> expired = sandboxRepository.listRunningStartedBefore(cutoff, batchLimit);
        for (BrowserSandbox sandbox : expired) {
            try {
                log.info("Auto-pausing expired browser sandbox={} assistant={} startedAt={}",
                        sandbox.id(), sandbox.assistantId(), sandbox.lastStartedAt());
                browserProvider.pauseAndBackup(sandbox.userId(), sandbox.assistantId());
            } catch (RuntimeException ex) {
                log.warn("Failed to auto-pause expired browser sandbox={} assistant={}: {}",
                        sandbox.id(), sandbox.assistantId(), ex.getMessage());
            }
        }
    }
}
