package app.maltese.yuki.domain.assistant;

import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.JsonObject;

/**
 * Creation command for {@link AssistantTemplate}.
 */
public record NewAssistantTemplate(
        String name,
        String avatarUrl,
        String bio,
        String systemPrompt,
        String defaultModelName,
        JsonObject defaultModelConfig,
        JsonObject defaultToolConfig,
        int sortOrder,
        boolean enabled
) {
    public NewAssistantTemplate {
        name = DomainPreconditions.requireNonBlank(name, "name").trim();
        avatarUrl = avatarUrl == null ? "" : avatarUrl.trim();
        bio = bio == null ? "" : bio.trim();
        systemPrompt = systemPrompt == null ? "" : systemPrompt;
        defaultModelName = defaultModelName == null ? "" : defaultModelName.trim();
        defaultModelConfig = defaultModelConfig == null ? JsonObject.EMPTY_OBJECT : defaultModelConfig;
        defaultToolConfig = defaultToolConfig == null ? JsonObject.EMPTY_OBJECT : defaultToolConfig;
    }
}
