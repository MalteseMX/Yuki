package app.maltese.yuki.api.analytics;

import app.maltese.yuki.api.error.ApiException;
import app.maltese.yuki.domain.telemetry.AnalyticsQueryRepository;
import app.maltese.yuki.domain.telemetry.LatencyPercentiles;
import app.maltese.yuki.domain.telemetry.PlatformOverviewMetrics;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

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
}
