package app.maltese.yuki.worker.desktop;

import app.maltese.yuki.domain.desktop.DesktopProvider;
import app.maltese.yuki.domain.desktop.DesktopSandbox;
import app.maltese.yuki.domain.desktop.DesktopSandboxRepository;
import app.maltese.yuki.domain.desktop.DesktopStatus;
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

class IdleDesktopReaperTest {

    @Test
    void reapsExpiredDesktopsAndIsolatesPerSandboxErrors() {
        Instant now = Instant.parse("2026-12-17T09:00:00Z");
        Clock clock = Clock.fixed(now, ZoneOffset.UTC);
        DesktopSandboxRepository repo = mock(DesktopSandboxRepository.class);
        DesktopProvider provider = mock(DesktopProvider.class);

        UUID u1 = UUID.randomUUID();
        UUID a1 = UUID.randomUUID();
        UUID u2 = UUID.randomUUID();
        UUID a2 = UUID.randomUUID();

        DesktopSandbox s1 = new DesktopSandbox(
                UUID.randomUUID(), u1, a1, "sbx-1", "yuki-desktop-v1",
                DesktopStatus.RUNNING, "", "", "", "",
                now.minus(Duration.ofMinutes(20)), null, null, now.minus(Duration.ofMinutes(20)), now);
        DesktopSandbox s2 = new DesktopSandbox(
                UUID.randomUUID(), u2, a2, "sbx-2", "yuki-desktop-v1",
                DesktopStatus.RUNNING, "", "", "", "",
                now.minus(Duration.ofMinutes(25)), null, null, now.minus(Duration.ofMinutes(25)), now);

        when(provider.isEnabled()).thenReturn(true);
        when(repo.listRunningStartedBefore(now.minus(Duration.ofMinutes(15)), 50))
                .thenReturn(List.of(s1, s2));
        doThrow(new RuntimeException("transient E2B error")).when(provider).pauseAndBackup(u1, a1);

        IdleDesktopReaper reaper = new IdleDesktopReaper(repo, provider, Duration.ofMinutes(15), 50, clock);
        reaper.reapExpiredDesktops();

        verify(provider).pauseAndBackup(u1, a1);
        verify(provider).pauseAndBackup(u2, a2);
    }
}
