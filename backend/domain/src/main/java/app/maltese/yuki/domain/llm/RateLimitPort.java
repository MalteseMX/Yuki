package app.maltese.yuki.domain.llm;

/**
 * Distributed RPM + TPM rate-limiter port (implemented with atomic Redis Lua script).
 */
public interface RateLimitPort {

    record LimitDecision(boolean allowed, long remainingRpm, long remainingTpm, long retryAfterMs) {
    }

    LimitDecision tryAcquire(String scope, String id, int rpmLimit, long tpmLimit, long estimatedTokens);

    /**
     * Adjusts the TPM bucket after completion using {@code actualTokens - estimatedTokens}.
     */
    void reconcileTokens(String scope, String id, long tokenDelta);
}
