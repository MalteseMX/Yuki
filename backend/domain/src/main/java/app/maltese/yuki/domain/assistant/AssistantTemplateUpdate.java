package app.maltese.yuki.domain.assistant;

import app.maltese.yuki.domain.shared.JsonObject;

/**
 * Partial update command for {@link AssistantTemplate}. {@code null} fields leave existing values unchanged.
 */
public record AssistantTemplateUpdate(
        String name,
        String avatarUrl,
        String bio,
        String systemPrompt,
        String defaultModelName,
        JsonObject defaultModelConfig,
        JsonObject defaultToolConfig,
        Integer sortOrder,
        Boolean enabled
) {
}
