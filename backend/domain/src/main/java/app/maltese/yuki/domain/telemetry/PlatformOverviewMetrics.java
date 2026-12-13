package app.maltese.yuki.domain.telemetry;

import java.time.Instant;
import java.util.List;

/**
 * Aggregated platform overview metrics computed over ClickHouse OLAP tables.
 */
public record PlatformOverviewMetrics(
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
        List<AssistantCostBreakdown> assistantBreakdowns,
        String analyticsSource
) {

    public PlatformOverviewMetrics {
        totalRequests = Math.max(0L, totalRequests);
        failedRequests = Math.max(0L, failedRequests);
        totalInputTokens = Math.max(0L, totalInputTokens);
        totalCachedTokens = Math.max(0L, totalCachedTokens);
        totalOutputTokens = Math.max(0L, totalOutputTokens);
        totalReasoningTokens = Math.max(0L, totalReasoningTokens);
        promptCacheHitRate = Double.isFinite(promptCacheHitRate)
                ? Math.max(0.0, Math.min(1.0, promptCacheHitRate))
                : 0.0;
        ttft = ttft == null ? LatencyPercentiles.ZERO : ttft;
        duration = duration == null ? LatencyPercentiles.ZERO : duration;
        totalToolCalls = Math.max(0L, totalToolCalls);
        blockedToolCalls = Math.max(0L, blockedToolCalls);
        modelBreakdowns = modelBreakdowns == null ? List.of() : List.copyOf(modelBreakdowns);
        assistantBreakdowns = assistantBreakdowns == null ? List.of() : List.copyOf(assistantBreakdowns);
        analyticsSource = (analyticsSource == null || analyticsSource.isBlank()) ? "clickhouse" : analyticsSource;
    }

    public static PlatformOverviewMetrics empty(Instant from, Instant to, String source) {
        return new PlatformOverviewMetrics(
                from, to, 0L, 0L, 0L, 0L, 0L, 0L, 0.0, 0L,
                LatencyPercentiles.ZERO, LatencyPercentiles.ZERO,
                0L, 0L, List.of(), List.of(), source);
    }
}
