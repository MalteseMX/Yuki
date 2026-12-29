package app.maltese.yuki.domain.telemetry;

import java.time.Instant;

/**
 * Single time-bucket point for platform overview trend charts.
 */
public record OverviewTimeSeriesPoint(
        Instant bucketStart,
        long requestCount,
        long failedRequests,
        long inputTokens,
        long cachedTokens,
        long outputTokens,
        long reasoningTokens,
        long costMicros,
        double ttftP50Ms,
        double ttftP95Ms,
        double durationP95Ms,
        long toolCalls,
        long blockedToolCalls
) {
    public OverviewTimeSeriesPoint {
        bucketStart = bucketStart == null ? Instant.EPOCH : bucketStart;
        requestCount = Math.max(0L, requestCount);
        failedRequests = Math.max(0L, failedRequests);
        inputTokens = Math.max(0L, inputTokens);
        cachedTokens = Math.max(0L, cachedTokens);
        outputTokens = Math.max(0L, outputTokens);
        reasoningTokens = Math.max(0L, reasoningTokens);
        ttftP50Ms = Double.isFinite(ttftP50Ms) ? Math.max(0.0, ttftP50Ms) : 0.0;
        ttftP95Ms = Double.isFinite(ttftP95Ms) ? Math.max(0.0, ttftP95Ms) : 0.0;
        durationP95Ms = Double.isFinite(durationP95Ms) ? Math.max(0.0, durationP95Ms) : 0.0;
        toolCalls = Math.max(0L, toolCalls);
        blockedToolCalls = Math.max(0L, blockedToolCalls);
    }
}
