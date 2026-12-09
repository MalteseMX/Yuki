package app.maltese.yuki.domain.assistant;

import app.maltese.yuki.domain.shared.JsonObject;

import java.util.UUID;

public record AssistantUpdate(
        String name,
        UUID avatarAssetId,
        boolean clearAvatar,
        String bio,
        String systemPrompt,
        String modelName,
        JsonObject modelConfig,
        JsonObject toolConfig,
        Boolean pinned,
        Boolean archived
) {
}
