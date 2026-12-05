package app.maltese.yuki.domain.conversation;

import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.JsonObject;
import app.maltese.yuki.domain.shared.ReasoningEffort;

import java.util.UUID;

public record NewConversation(
        UUID userId,
        UUID folderId,
        String title,
        UUID defaultAgentProfileId,
        String modelName,
        ReasoningEffort reasoningEffort,
        JsonObject modelConfig
) {

    public NewConversation {
        DomainPreconditions.requireNonNull(userId, "userId");
        title = (title == null || title.isBlank()) ? "New Conversation" : title.trim();
        modelName = (modelName == null || modelName.isBlank()) ? "gpt-5.2" : modelName.trim();
        reasoningEffort = reasoningEffort == null ? ReasoningEffort.MEDIUM : reasoningEffort;
        modelConfig = modelConfig == null ? JsonObject.EMPTY_OBJECT : modelConfig;
    }
}
