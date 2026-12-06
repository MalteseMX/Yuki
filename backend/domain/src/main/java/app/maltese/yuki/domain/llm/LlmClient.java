package app.maltese.yuki.domain.llm;

/**
 * Upstream LLM invocation port implemented by {@code agent} (SSE client, resilience gateway, TCC billing).
 */
public interface LlmClient {

    LlmResponse streamResponse(LlmRequest request, LlmStreamListener listener);
}
