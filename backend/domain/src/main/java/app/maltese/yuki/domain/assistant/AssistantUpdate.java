package app.maltese.yuki.domain.assistant;

import app.maltese.yuki.domain.shared.RawJson;

import java.util.UUID;

public record AssistantUpdate(
        String name,
        UUID avatarAssetId,
        boolean clearAvatar,
        String bio,
        String systemPrompt,
        String modelName,
        RawJson modelConfig,
        RawJson toolConfig,
        Boolean pinned,
        Boolean archived
) {
}
