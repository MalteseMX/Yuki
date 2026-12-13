package app.maltese.yuki.api.analytics;

import app.maltese.yuki.api.error.ApiException;
import app.maltese.yuki.api.error.ErrorCode;
import app.maltese.yuki.domain.telemetry.AnalyticsQueryRepository;
import app.maltese.yuki.domain.telemetry.PlatformOverviewMetrics;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/**
 * Admin platform overview service backed by ClickHouse with graceful fallback when analytics
 * storage is disabled or temporarily unreachable.
 */
public final class AdminOverviewService {

    private static final Logger log = LoggerFactory.getLogger(AdminOverviewService.class);
    private static final Duration DEFAULT_WINDOW = Duration.ofHours(24);
    private static final Duration MAX_WINDOW = Duration.ofDays(90);

    private final AnalyticsQueryRepository analyticsRepository;
    private final Clock clock;

    public AdminOverviewService(AnalyticsQueryRepository analyticsRepository, Clock clock) {
        this.analyticsRepository = analyticsRepository;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    public PlatformOverviewMetrics getOverview(Instant from, Instant to, UUID userId) {
        Instant effectiveTo = to == null ? clock.instant() : to;
        Instant effectiveFrom = from == null ? effectiveTo.minus(DEFAULT_WINDOW) : from;

        if (!effectiveFrom.isBefore(effectiveTo)) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "'from' must be strictly before 'to'");
        }
        if (Duration.between(effectiveFrom, effectiveTo).compareTo(MAX_WINDOW) > 0) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "time window must not exceed 90 days");
        }

        if (analyticsRepository == null) {
            return PlatformOverviewMetrics.empty(effectiveFrom, effectiveTo, "disabled");
        }
        try {
            return analyticsRepository.queryOverview(effectiveFrom, effectiveTo, userId);
        } catch (RuntimeException ex) {
            log.warn("ClickHouse overview query failed; returning degraded empty metrics: {}", ex.getMessage());
            return PlatformOverviewMetrics.empty(effectiveFrom, effectiveTo, "degraded");
        }
    }
}
