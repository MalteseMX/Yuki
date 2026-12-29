package app.maltese.yuki.domain.telemetry;

/**
 * Summary KPIs for the immediately preceding equal-length window, powering period-over-period deltas.
 */
public record PreviousPeriodSummary(
        long totalRequests,
        long failedRequests,
        long totalInputTokens,
        long totalCachedTokens,
        double promptCacheHitRate,
        long totalCostMicros,
        long totalToolCalls,
        long blockedToolCalls,
        double ttftP95Ms,
        double durationP95Ms
) {
    public static final PreviousPeriodSummary ZERO =
            new PreviousPeriodSummary(0L, 0L, 0L, 0L, 0.0, 0L, 0L, 0L, 0.0, 0.0);

    public PreviousPeriodSummary {
        totalRequests = Math.max(0L, totalRequests);
        failedRequests = Math.max(0L, failedRequests);
        totalInputTokens = Math.max(0L, totalInputTokens);
        totalCachedTokens = Math.max(0L, totalCachedTokens);
        promptCacheHitRate = Double.isFinite(promptCacheHitRate)
                ? Math.max(0.0, Math.min(1.0, promptCacheHitRate))
                : 0.0;
        totalToolCalls = Math.max(0L, totalToolCalls);
        blockedToolCalls = Math.max(0L, blockedToolCalls);
        ttftP95Ms = Double.isFinite(ttftP95Ms) ? Math.max(0.0, ttftP95Ms) : 0.0;
        durationP95Ms = Double.isFinite(durationP95Ms) ? Math.max(0.0, durationP95Ms) : 0.0;
    }
}
