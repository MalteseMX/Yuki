package app.maltese.yuki.domain.assistant;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AssistantWebhookRepository {

    AssistantWebhook create(NewAssistantWebhook webhook);

    Optional<AssistantWebhook> findById(UUID userId, UUID webhookId);

    Optional<AssistantWebhook> findActiveByTokenHash(String tokenHash);

    List<AssistantWebhook> listByAssistant(UUID userId, UUID assistantId);

    Optional<AssistantWebhook> update(UUID userId, UUID webhookId, AssistantWebhookUpdate patch);

    Optional<AssistantWebhook> rotateToken(UUID userId, UUID webhookId, String newTokenHash, String newTokenPrefix);

    void recordTrigger(UUID webhookId, Instant triggeredAt, String status, String error);

    boolean softDelete(UUID userId, UUID webhookId);
}
