package app.maltese.yuki.domain.assistant;

import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.JsonObject;

import java.time.Instant;
import java.util.UUID;

public record AssistantTemplate(
        UUID id,
        String name,
        String avatarUrl,
        String bio,
        String systemPrompt,
        String defaultModelName,
        JsonObject defaultModelConfig,
        JsonObject defaultToolConfig,
        int sortOrder,
        boolean enabled,
        Instant createdAt,
        Instant updatedAt
) {

    public AssistantTemplate {
        DomainPreconditions.requireNonNull(id, "id");
        DomainPreconditions.requireNonBlank(name, "name");
        avatarUrl = avatarUrl == null ? "" : avatarUrl;
        bio = bio == null ? "" : bio;
        systemPrompt = systemPrompt == null ? "" : systemPrompt;
        defaultModelName = defaultModelName == null ? "" : defaultModelName.trim();
        defaultModelConfig = defaultModelConfig == null ? JsonObject.EMPTY_OBJECT : defaultModelConfig;
        defaultToolConfig = defaultToolConfig == null ? JsonObject.EMPTY_OBJECT : defaultToolConfig;
        DomainPreconditions.requireNonNull(createdAt, "createdAt");
        DomainPreconditions.requireNonNull(updatedAt, "updatedAt");
    }
}
