package app.maltese.yuki.domain.assistant;

import app.maltese.yuki.domain.shared.RawJson;

/**
 * Partial update command for {@link AssistantTemplate}. {@code null} fields leave existing values unchanged.
 */
public record AssistantTemplateUpdate(
        String name,
        String avatarUrl,
        String bio,
        String systemPrompt,
        String defaultModelName,
        RawJson defaultModelConfig,
        RawJson defaultToolConfig,
        Integer sortOrder,
        Boolean enabled
) {
}
