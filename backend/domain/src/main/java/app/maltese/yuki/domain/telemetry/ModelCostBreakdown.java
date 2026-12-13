package app.maltese.yuki.domain.telemetry;

/**
 * Per-model request, token, and micro-USD cost attribution slice.
 */
public record ModelCostBreakdown(
        String model,
        long requestCount,
        long inputTokens,
        long cachedTokens,
        long outputTokens,
        long reasoningTokens,
        long costMicros
) {
    public ModelCostBreakdown {
        model = (model == null || model.isBlank()) ? "unknown" : model;
        requestCount = Math.max(0L, requestCount);
        inputTokens = Math.max(0L, inputTokens);
        cachedTokens = Math.max(0L, cachedTokens);
        outputTokens = Math.max(0L, outputTokens);
        reasoningTokens = Math.max(0L, reasoningTokens);
    }
}
