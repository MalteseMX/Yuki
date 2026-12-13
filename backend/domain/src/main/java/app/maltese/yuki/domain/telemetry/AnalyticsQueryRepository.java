package app.maltese.yuki.domain.telemetry;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * OLAP query port backed by ClickHouse for admin overview dashboards and audit search.
 */
public interface AnalyticsQueryRepository {

    PlatformOverviewMetrics queryOverview(Instant from, Instant to, UUID userId);

    List<AuditLogRecord> searchAuditLogs(AuditLogQuery query);
}
