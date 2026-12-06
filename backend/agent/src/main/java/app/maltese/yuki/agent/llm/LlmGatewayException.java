package app.maltese.yuki.agent.llm;

/**
 * Upstream LLM invocation exception separating transient (retryable / circuit-breaking) failures
 * from deterministic 4xx client validation errors.
 */
public final class LlmGatewayException extends RuntimeException {

    private final int statusCode;
    private final boolean retryable;

    public LlmGatewayException(String message, int statusCode, boolean retryable) {
        super(message);
        this.statusCode = statusCode;
        this.retryable = retryable;
    }

    public LlmGatewayException(String message, int statusCode, boolean retryable, Throwable cause) {
        super(message, cause);
        this.statusCode = statusCode;
        this.retryable = retryable;
    }

    public int statusCode() {
        return statusCode;
    }

    public boolean retryable() {
        return retryable;
    }
}
