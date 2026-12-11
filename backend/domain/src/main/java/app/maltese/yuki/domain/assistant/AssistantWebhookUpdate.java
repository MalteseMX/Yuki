package app.maltese.yuki.domain.assistant;

public record AssistantWebhookUpdate(
        String name,
        String description,
        Boolean enabled
) {
}
