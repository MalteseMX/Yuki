package app.maltese.yuki.domain.llm;

import app.maltese.yuki.domain.shared.TokenUsage;

import java.util.List;

/**
 * Completed stateless LLM response with full output items (including encrypted reasoning) and token usage.
 */
public record LlmResponse(
        String responseId,
        List<LlmInputItem> outputItems,
        TokenUsage usage,
        long ttftMs,
        long durationMs
) {

    public LlmResponse {
        responseId = responseId == null ? "" : responseId;
        outputItems = outputItems == null ? List.of() : List.copyOf(outputItems);
        usage = usage == null ? TokenUsage.ZERO : usage;
    }
}
