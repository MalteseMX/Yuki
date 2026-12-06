package app.maltese.yuki.domain.llm;

/**
 * Streaming callback listener invoked during OpenAI Responses SSE consumption.
 */
public interface LlmStreamListener {

    LlmStreamListener NOOP = new LlmStreamListener() {
    };

    default void onTextDelta(String delta) {
    }

    default void onReasoningDelta(String delta) {
    }

    default void onItemDone(LlmInputItem item) {
    }

    default void onHeartbeat() {
    }
}
