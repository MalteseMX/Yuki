package app.maltese.yuki.domain.telemetry;

import java.util.UUID;

/**
 * Per-assistant request, token, and micro-USD cost attribution slice.
 */
public record AssistantCostBreakdown(
        UUID assistantId,
        long requestCount,
        long inputTokens,
        long cachedTokens,
        long outputTokens,
        long costMicros
) {
    public AssistantCostBreakdown {
        assistantId = assistantId == null ? LlmSpanRecord.ZERO_UUID : assistantId;
        requestCount = Math.max(0L, requestCount);
        inputTokens = Math.max(0L, inputTokens);
        cachedTokens = Math.max(0L, cachedTokens);
        outputTokens = Math.max(0L, outputTokens);
    }
}
