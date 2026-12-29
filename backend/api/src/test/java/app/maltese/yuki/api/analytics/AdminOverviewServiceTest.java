package app.maltese.yuki.api.analytics;

import app.maltese.yuki.api.error.ApiException;
import app.maltese.yuki.domain.admin.AdminConsoleRepository;
import app.maltese.yuki.domain.admin.AdminOperationalStats;
import app.maltese.yuki.domain.admin.AssistantIdentity;
import app.maltese.yuki.domain.telemetry.AnalyticsQueryRepository;
import app.maltese.yuki.domain.telemetry.AssistantCostBreakdown;
import app.maltese.yuki.domain.telemetry.LatencyPercentiles;
import app.maltese.yuki.domain.telemetry.PlatformOverviewMetrics;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AdminOverviewServiceTest {

    private static final Clock FIXED_CLOCK =
            Clock.fixed(Instant.parse("2026-12-16T12:00:00Z"), ZoneOffset.UTC);
    private static final Instant WINDOW_START = Instant.parse("2026-12-16T00:00:00Z");
    private static final Instant WINDOW_END = Instant.parse("2026-12-16T12:00:00Z");

    @Test
    void returnsClickHouseMetricsWhenAnalyticsRepositoryIsEnabled() {
        AnalyticsQueryRepository analyticsRepo = mock(AnalyticsQueryRepository.class);
        PlatformOverviewMetrics expected = new PlatformOverviewMetrics(
                WINDOW_START, WINDOW_END, 42, 1, 100_000, 75_000, 12_000, 2_000, 0.75, 950_000,
                new LatencyPercentiles(110, 320, 480),
                new LatencyPercentiles(900, 2100, 3500),
                18, 2, List.of(), List.of(), "clickhouse");
        when(analyticsRepo.queryOverview(WINDOW_START, WINDOW_END, null)).thenReturn(expected);

        AdminOverviewService service = new AdminOverviewService(analyticsRepo, FIXED_CLOCK);

        PlatformOverviewMetrics actual = service.getOverview(WINDOW_START, WINDOW_END, null);
        assertThat(actual.totalRequests()).isEqualTo(42);
        assertThat(actual.promptCacheHitRate()).isEqualTo(0.75);
        assertThat(actual.analyticsSource()).isEqualTo("clickhouse");
    }

    @Test
    void rejectsReversedTimeWindow() {
        AnalyticsQueryRepository analyticsRepo = mock(AnalyticsQueryRepository.class);
        AdminOverviewService service = new AdminOverviewService(analyticsRepo, FIXED_CLOCK);

        assertThatThrownBy(() -> service.getOverview(WINDOW_END, WINDOW_START, null))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("strictly before");
    }

    @Test
    void returnsDisabledMetricsWhenAnalyticsRepositoryIsAbsent() {
        AdminOverviewService service = new AdminOverviewService(null, FIXED_CLOCK);

        PlatformOverviewMetrics metrics = service.getOverview(null, null, null);
        assertThat(metrics.analyticsSource()).isEqualTo("disabled");
        assertThat(metrics.totalRequests()).isZero();
    }

    @Test
    void degradesGracefullyWhenClickHouseQueryFails() {
        AnalyticsQueryRepository analyticsRepo = mock(AnalyticsQueryRepository.class);
        when(analyticsRepo.queryOverview(any(), any(), any()))
                .thenThrow(new IllegalStateException("clickhouse unavailable"));

        AdminOverviewService service = new AdminOverviewService(analyticsRepo, FIXED_CLOCK);

        PlatformOverviewMetrics metrics = service.getOverview(WINDOW_START, WINDOW_END, null);
        assertThat(metrics.analyticsSource()).isEqualTo("degraded");
    }

    @Test
    void enrichesAssistantIdentitiesFromPostgresInFullOverview() {
        UUID aid = UUID.randomUUID();
        UUID uid = UUID.randomUUID();
        AnalyticsQueryRepository analyticsRepo = mock(AnalyticsQueryRepository.class);
        AdminConsoleRepository adminRepo = mock(AdminConsoleRepository.class);

        PlatformOverviewMetrics base = new PlatformOverviewMetrics(
                WINDOW_START, WINDOW_END, 10, 0, 5000, 3000, 1000, 100, 0.6, 120_000,
                LatencyPercentiles.ZERO, LatencyPercentiles.ZERO, 3, 0, List.of(),
                List.of(new AssistantCostBreakdown(aid, 10, 5000, 3000, 1000, 120_000)),
                "clickhouse");
        when(analyticsRepo.queryOverview(WINDOW_START, WINDOW_END, null)).thenReturn(base);
        when(analyticsRepo.searchAuditLogs(any())).thenReturn(List.of());
        when(adminRepo.loadOperationalStats()).thenReturn(AdminOperationalStats.ZERO);
        when(adminRepo.resolveAssistantIdentities(List.of(aid))).thenReturn(
                Map.of(aid, new AssistantIdentity(aid, "代码架构师", uid, "Maxwell", "max@yuki.dev")));

        AdminOverviewService service = new AdminOverviewService(analyticsRepo, adminRepo, FIXED_CLOCK);
        AdminOverviewService.AdminOverviewView view = service.getFullOverview(WINDOW_START, WINDOW_END, null);

        assertThat(view.assistantBreakdowns()).hasSize(1);
        assertThat(view.assistantBreakdowns().get(0).assistantName()).isEqualTo("代码架构师");
        assertThat(view.assistantBreakdowns().get(0).userDisplayName()).isEqualTo("Maxwell");
        assertThat(view.assistantBreakdowns().get(0).userEmail()).isEqualTo("max@yuki.dev");
    }
}
