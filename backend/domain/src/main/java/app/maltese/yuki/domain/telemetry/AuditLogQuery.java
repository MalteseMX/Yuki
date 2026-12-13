package app.maltese.yuki.domain.telemetry;

import java.time.Instant;
import java.util.UUID;

/**
 * Multi-dimensional filter criteria for ClickHouse audit log search.
 */
public record AuditLogQuery(
        UUID userId,
        String category,
        String action,
        String severity,
        String outcome,
        String keyword,
        Instant from,
        Instant to,
        int limit,
        int offset
) {

    public AuditLogQuery {
        limit = Math.max(1, Math.min(limit <= 0 ? 50 : limit, 500));
        offset = Math.max(0, offset);
    }
}
