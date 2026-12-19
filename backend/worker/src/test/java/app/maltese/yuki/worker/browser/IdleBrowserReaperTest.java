package app.maltese.yuki.worker.browser;

import app.maltese.yuki.domain.browser.BrowserProvider;
import app.maltese.yuki.domain.browser.BrowserSandbox;
import app.maltese.yuki.domain.browser.BrowserSandboxRepository;
import app.maltese.yuki.domain.browser.BrowserStatus;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class IdleBrowserReaperTest {

    @Test
    void reapsExpiredBrowsersAndIsolatesPerSandboxErrors() {
        Instant now = Instant.parse("2026-12-23T09:00:00Z");
        Clock clock = Clock.fixed(now, ZoneOffset.UTC);
        BrowserSandboxRepository repo = mock(BrowserSandboxRepository.class);
        BrowserProvider provider = mock(BrowserProvider.class);

        UUID u1 = UUID.randomUUID();
        UUID a1 = UUID.randomUUID();
        UUID u2 = UUID.randomUUID();
        UUID a2 = UUID.randomUUID();

        BrowserSandbox s1 = new BrowserSandbox(
                UUID.randomUUID(), u1, a1, "sbx-1", "yuki-browser-v1",
                BrowserStatus.RUNNING, "", "", "", "",
                now.minus(Duration.ofMinutes(20)), null, null, now.minus(Duration.ofMinutes(20)), now);
        BrowserSandbox s2 = new BrowserSandbox(
                UUID.randomUUID(), u2, a2, "sbx-2", "yuki-browser-v1",
                BrowserStatus.RUNNING, "", "", "", "",
                now.minus(Duration.ofMinutes(25)), null, null, now.minus(Duration.ofMinutes(25)), now);

        when(provider.isEnabled()).thenReturn(true);
        when(repo.listRunningStartedBefore(now.minus(Duration.ofMinutes(15)), 50))
                .thenReturn(List.of(s1, s2));
        doThrow(new RuntimeException("transient E2B error")).when(provider).pauseAndBackup(u1, a1);

        IdleBrowserReaper reaper = new IdleBrowserReaper(repo, provider, Duration.ofMinutes(15), 50, clock);
        reaper.reapExpiredBrowsers();

        verify(provider).pauseAndBackup(u1, a1);
        verify(provider).pauseAndBackup(u2, a2);
    }
}
