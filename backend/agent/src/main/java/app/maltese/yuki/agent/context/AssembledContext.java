package app.maltese.yuki.agent.context;

import app.maltese.yuki.domain.agent.ContextCheckpoint;
import app.maltese.yuki.domain.agent.ContextItem;
import app.maltese.yuki.domain.llm.LlmInputItem;

import java.util.List;

/**
 * Result of Step 1 context assembly for a single conversation epoch.
 */
public record AssembledContext(
        int epoch,
        ContextCheckpoint checkpoint,
        List<ContextItem> persistedItems,
        List<LlmInputItem> llmInputItems,
        int estimatedTokens
) {

    public AssembledContext {
        persistedItems = persistedItems == null ? List.of() : List.copyOf(persistedItems);
        llmInputItems = llmInputItems == null ? List.of() : List.copyOf(llmInputItems);
    }
}
