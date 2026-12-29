package app.maltese.yuki.domain.assistant;

import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.RawJson;

import java.util.UUID;

public record NewAssistant(
        UUID userId,
        String name,
        UUID avatarAssetId,
        String bio,
        String systemPrompt,
        String modelName,
        RawJson modelConfig,
        RawJson toolConfig
) {

    public NewAssistant {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonBlank(name, "name");
        bio = bio == null ? "" : bio;
        systemPrompt = systemPrompt == null ? "" : systemPrompt;
        modelName = modelName == null ? "" : modelName.trim();
        modelConfig = modelConfig == null ? RawJson.EMPTY_OBJECT : modelConfig;
        toolConfig = toolConfig == null ? RawJson.EMPTY_OBJECT : toolConfig;
    }
}
