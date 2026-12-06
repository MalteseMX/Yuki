package app.maltese.yuki.agent.context;

import app.maltese.yuki.domain.llm.LlmInputItem;

/**
 * Output of Step 2 reminder construction, carrying the optional new global L1 revision to persist
 * on {@code conversations.last_injected_core_rev}.
 */
public record ReminderOutput(
        String renderedText,
        LlmInputItem inputItem,
        Long injectedCoreRev,
        int estimatedTokens,
        boolean softStepWarningTriggered
) {
}
