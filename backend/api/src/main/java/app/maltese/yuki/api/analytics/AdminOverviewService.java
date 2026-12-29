package app.maltese.yuki.api.analytics;

import app.maltese.yuki.api.error.ApiException;
import app.maltese.yuki.api.error.ErrorCode;
import app.maltese.yuki.domain.admin.AdminConsoleRepository;
import app.maltese.yuki.domain.admin.AdminOperationalStats;
import app.maltese.yuki.domain.admin.AssistantIdentity;
import app.maltese.yuki.domain.telemetry.AnalyticsQueryRepository;
import app.maltese.yuki.domain.telemetry.AssistantCostBreakdown;
import app.maltese.yuki.domain.telemetry.AuditLogQuery;
import app.maltese.yuki.domain.telemetry.AuditLogRecord;
import app.maltese.yuki.domain.telemetry.ErrorBreakdown;
import app.maltese.yuki.domain.telemetry.LatencyPercentiles;
import app.maltese.yuki.domain.telemetry.ModelCostBreakdown;
import app.maltese.yuki.domain.telemetry.OverviewTimeSeriesPoint;
import app.maltese.yuki.domain.telemetry.PlatformOverviewMetrics;
import app.maltese.yuki.domain.telemetry.PreviousPeriodSummary;
import app.maltese.yuki.domain.telemetry.ReviewFunnelSummary;
import app.maltese.yuki.domain.telemetry.RoleSourceBreakdown;
import app.maltese.yuki.domain.telemetry.ToolUsageBreakdown;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Admin platform overview service combining ClickHouse OLAP analytics with real-time
 * PostgreSQL operational counters and human-readable assistant identities.
 */
public final class AdminOverviewService {

    public record EnrichedAssistantCostBreakdown(
            UUID assistantId,
            String assistantName,
            UUID userId,
            String userDisplayName,
            String userEmail,
            long requestCount,
            long inputTokens,
            long cachedTokens,
            long outputTokens,
            long costMicros
    ) {
    }

    public record OverviewAlertItem(
            UUID id,
            Instant occurredAt,
            String category,
            String action,
            String severity,
            String outcome,
            String resourceType,
            String resourceId
    ) {
    }

    public record AdminOverviewView(
            Instant from,
            Instant to,
            long totalRequests,
            long failedRequests,
            long totalInputTokens,
            long totalCachedTokens,
            long totalOutputTokens,
            long totalReasoningTokens,
            double promptCacheHitRate,
            long totalCostMicros,
            LatencyPercentiles ttft,
            LatencyPercentiles duration,
            long totalToolCalls,
            long blockedToolCalls,
            List<ModelCostBreakdown> modelBreakdowns,
            List<EnrichedAssistantCostBreakdown> assistantBreakdowns,
            String analyticsSource,
            AdminOperationalStats operational,
            PreviousPeriodSummary previous,
            List<OverviewTimeSeriesPoint> timeSeries,
            List<RoleSourceBreakdown> roleBreakdowns,
            List<ToolUsageBreakdown> toolBreakdowns,
            List<ErrorBreakdown> errorBreakdowns,
            ReviewFunnelSummary reviewFunnel,
            List<OverviewAlertItem> recentAlerts
    ) {
        static AdminOverviewView from(
                PlatformOverviewMetrics m,
                AdminOperationalStats op,
                List<EnrichedAssistantCostBreakdown> enrichedAssistants,
                List<OverviewAlertItem> alerts) {
            return new AdminOverviewView(
                    m.from(), m.to(), m.totalRequests(), m.failedRequests(),
                    m.totalInputTokens(), m.totalCachedTokens(), m.totalOutputTokens(),
                    m.totalReasoningTokens(), m.promptCacheHitRate(), m.totalCostMicros(),
                    m.ttft(), m.duration(), m.totalToolCalls(), m.blockedToolCalls(),
                    m.modelBreakdowns(), enrichedAssistants, m.analyticsSource(),
                    op == null ? AdminOperationalStats.ZERO : op,
                    m.previous(), m.timeSeries(), m.roleBreakdowns(), m.toolBreakdowns(),
                    m.errorBreakdowns(), m.reviewFunnel(), alerts);
        }
    }

    private static final Logger log = LoggerFactory.getLogger(AdminOverviewService.class);
    private static final Duration DEFAULT_WINDOW = Duration.ofHours(24);
    private static final Duration MAX_WINDOW = Duration.ofDays(90);

    private final AnalyticsQueryRepository analyticsRepository;
    private final AdminConsoleRepository adminConsoleRepository;
    private final Clock clock;

    public AdminOverviewService(AnalyticsQueryRepository analyticsRepository, Clock clock) {
        this(analyticsRepository, null, clock);
    }

    public AdminOverviewService(
            AnalyticsQueryRepository analyticsRepository,
            AdminConsoleRepository adminConsoleRepository,
            Clock clock) {
        this.analyticsRepository = analyticsRepository;
        this.adminConsoleRepository = adminConsoleRepository;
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

    public AdminOverviewView getFullOverview(Instant from, Instant to, UUID userId) {
        PlatformOverviewMetrics metrics = getOverview(from, to, userId);
        AdminOperationalStats operational = AdminOperationalStats.ZERO;
        Map<UUID, AssistantIdentity> identities = Map.of();

        if (adminConsoleRepository != null) {
            try {
                operational = adminConsoleRepository.loadOperationalStats();
            } catch (RuntimeException ex) {
                log.warn("Failed to load PostgreSQL operational stats: {}", ex.getMessage());
            }
            if (!metrics.assistantBreakdowns().isEmpty()) {
                try {
                    List<UUID> ids = metrics.assistantBreakdowns().stream()
                            .map(AssistantCostBreakdown::assistantId)
                            .toList();
                    identities = adminConsoleRepository.resolveAssistantIdentities(ids);
                } catch (RuntimeException ex) {
                    log.warn("Failed to enrich assistant identities: {}", ex.getMessage());
                }
            }
        }

        Map<UUID, AssistantIdentity> idLookup = identities;
        List<EnrichedAssistantCostBreakdown> enrichedAssistants = metrics.assistantBreakdowns().stream()
                .map(b -> {
                    AssistantIdentity info = idLookup.get(b.assistantId());
                    return new EnrichedAssistantCostBreakdown(
                            b.assistantId(),
                            info != null && info.assistantName() != null ? info.assistantName() : "",
                            info != null ? info.userId() : null,
                            info != null && info.userDisplayName() != null ? info.userDisplayName() : "",
                            info != null && info.userEmail() != null ? info.userEmail() : "",
                            b.requestCount(),
                            b.inputTokens(),
                            b.cachedTokens(),
                            b.outputTokens(),
                            b.costMicros());
                })
                .toList();

        List<OverviewAlertItem> recentAlerts = loadRecentAlerts(metrics.from(), metrics.to(), userId);
        return AdminOverviewView.from(metrics, operational, enrichedAssistants, recentAlerts);
    }

    private List<OverviewAlertItem> loadRecentAlerts(Instant from, Instant to, UUID userId) {
        if (analyticsRepository == null) {
            return List.of();
        }
        try {
            List<AuditLogRecord> combined = new ArrayList<>();
            combined.addAll(analyticsRepository.searchAuditLogs(new AuditLogQuery(
                    userId, null, null, "critical", null, null, from, to, 6, 0)));
            combined.addAll(analyticsRepository.searchAuditLogs(new AuditLogQuery(
                    userId, null, null, "high", null, null, from, to, 6, 0)));
            return combined.stream()
                    .sorted(Comparator.comparing(AuditLogRecord::occurredAt).reversed())
                    .limit(6)
                    .map(r -> new OverviewAlertItem(
                            r.eventId(),
                            r.occurredAt(),
                            r.category(),
                            r.action(),
                            r.severity(),
                            r.outcome(),
                            r.resourceType(),
                            r.resourceId()))
                    .toList();
        } catch (RuntimeException ex) {
            log.warn("Failed to load recent high-severity audit alerts: {}", ex.getMessage());
            return List.of();
        }
    }
}
