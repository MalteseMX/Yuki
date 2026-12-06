package app.maltese.yuki.domain.conversation;

import app.maltese.yuki.domain.shared.ReasoningEffort;

import java.util.UUID;

/**
 * Partial update patch for an existing conversation. Null fields are left unchanged unless
 * {@code clearFolder} is true.
 */
public record ConversationUpdate(
        UUID folderId,
        boolean clearFolder,
        String title,
        String modelName,
        ReasoningEffort reasoningEffort,
        Boolean pinned,
        Boolean archived
) {
}
