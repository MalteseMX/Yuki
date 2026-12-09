package app.maltese.yuki.domain.assistant;

import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.JsonObject;

import java.util.UUID;

public record NewAssistant(
        UUID userId,
        String name,
        UUID avatarAssetId,
        String bio,
        String systemPrompt,
        String modelName,
        JsonObject modelConfig,
        JsonObject toolConfig
) {

    public NewAssistant {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonBlank(name, "name");
        bio = bio == null ? "" : bio;
        systemPrompt = systemPrompt == null ? "" : systemPrompt;
        modelName = (modelName == null || modelName.isBlank()) ? "gpt-5.2" : modelName.trim();
        modelConfig = modelConfig == null ? JsonObject.EMPTY_OBJECT : modelConfig;
        toolConfig = toolConfig == null ? JsonObject.EMPTY_OBJECT : toolConfig;
    }
}
