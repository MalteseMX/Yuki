package app.maltese.yuki.agent.context;

import app.maltese.yuki.domain.llm.LlmInputItem;

/**
 * Output of reminder construction, carrying the optional new per-assistant L1 revision to persist
 * on {@code assistants.last_injected_core_rev}.
 */
public record ReminderOutput(
        String renderedText,
        LlmInputItem inputItem,
        Long injectedCoreRev,
        int estimatedTokens,
        boolean softStepWarningTriggered
) {
}
