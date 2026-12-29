package app.maltese.yuki.domain.telemetry;

/**
 * LLM request, token, and micro-USD cost attribution grouped by agent role and invocation source.
 */
public record RoleSourceBreakdown(
        String agentRole,
        String source,
        long requestCount,
        long inputTokens,
        long cachedTokens,
        long outputTokens,
        long reasoningTokens,
        long costMicros
) {
    public RoleSourceBreakdown {
        agentRole = (agentRole == null || agentRole.isBlank()) ? "main" : agentRole;
        source = (source == null || source.isBlank()) ? "chat" : source;
        requestCount = Math.max(0L, requestCount);
        inputTokens = Math.max(0L, inputTokens);
        cachedTokens = Math.max(0L, cachedTokens);
        outputTokens = Math.max(0L, outputTokens);
        reasoningTokens = Math.max(0L, reasoningTokens);
    }
}
