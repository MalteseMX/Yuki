package app.maltese.yuki.domain.telemetry;

/**
 * Per-model request, failure, latency, token, and micro-USD cost attribution slice.
 */
public record ModelCostBreakdown(
        String model,
        long requestCount,
        long failedRequests,
        long inputTokens,
        long cachedTokens,
        long outputTokens,
        long reasoningTokens,
        long costMicros,
        double avgTtftMs,
        double p95DurationMs
) {
    public ModelCostBreakdown(
            String model,
            long requestCount,
            long inputTokens,
            long cachedTokens,
            long outputTokens,
            long reasoningTokens,
            long costMicros) {
        this(model, requestCount, 0L, inputTokens, cachedTokens, outputTokens, reasoningTokens,
                costMicros, 0.0, 0.0);
    }

    public ModelCostBreakdown {
        model = (model == null || model.isBlank()) ? "unknown" : model;
        requestCount = Math.max(0L, requestCount);
        failedRequests = Math.max(0L, failedRequests);
        inputTokens = Math.max(0L, inputTokens);
        cachedTokens = Math.max(0L, cachedTokens);
        outputTokens = Math.max(0L, outputTokens);
        reasoningTokens = Math.max(0L, reasoningTokens);
        avgTtftMs = Double.isFinite(avgTtftMs) ? Math.max(0.0, avgTtftMs) : 0.0;
        p95DurationMs = Double.isFinite(p95DurationMs) ? Math.max(0.0, p95DurationMs) : 0.0;
    }
}
