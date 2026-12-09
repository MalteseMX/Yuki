package app.maltese.yuki.domain.assistant;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AssistantWebhookRepository {

    AssistantWebhook create(NewAssistantWebhook webhook);

    Optional<AssistantWebhook> findById(UUID userId, UUID webhookId);

    Optional<AssistantWebhook> findActiveByTokenHash(String tokenHash);

    List<AssistantWebhook> listByAssistant(UUID userId, UUID assistantId);

    boolean softDelete(UUID userId, UUID webhookId);
}
