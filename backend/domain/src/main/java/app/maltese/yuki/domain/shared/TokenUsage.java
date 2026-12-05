package app.maltese.yuki.domain.shared;

/**
 * Token accounting reported by upstream LLM responses.
 */
public record TokenUsage(
        long inputTokens,
        long cachedTokens,
        long outputTokens,
        long reasoningTokens
) {

    public static final TokenUsage ZERO = new TokenUsage(0, 0, 0, 0);

    public TokenUsage {
        DomainPreconditions.requireNonNegative(inputTokens, "inputTokens");
        DomainPreconditions.requireNonNegative(cachedTokens, "cachedTokens");
        DomainPreconditions.requireNonNegative(outputTokens, "outputTokens");
        DomainPreconditions.requireNonNegative(reasoningTokens, "reasoningTokens");
    }

    public long totalTokens() {
        return inputTokens + outputTokens;
    }

    public TokenUsage plus(TokenUsage other) {
        DomainPreconditions.requireNonNull(other, "other");
        return new TokenUsage(
                inputTokens + other.inputTokens,
                cachedTokens + other.cachedTokens,
                outputTokens + other.outputTokens,
                reasoningTokens + other.reasoningTokens);
    }
}
