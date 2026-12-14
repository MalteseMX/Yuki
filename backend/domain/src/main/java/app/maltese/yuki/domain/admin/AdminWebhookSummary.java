package app.maltese.yuki.domain.admin;

import java.time.Instant;
import java.util.UUID;

public record AdminWebhookSummary(
        UUID id,
        UUID userId,
        String userDisplayName,
        String userEmail,
        UUID assistantId,
        String assistantName,
        String name,
        String description,
        String tokenPrefix,
        boolean enabled,
        boolean disabledByAdmin,
        long triggerCount,
        Instant lastTriggeredAt,
        String lastStatus,
        String lastError,
        Instant createdAt,
        Instant updatedAt
) {
}
