package app.maltese.yuki.domain.admin;

import java.util.UUID;

/**
 * Lightweight assistant + owner identity resolved from PostgreSQL for enriching OLAP leaderboards.
 */
public record AssistantIdentity(
        UUID assistantId,
        String assistantName,
        UUID userId,
        String userDisplayName,
        String userEmail
) {
}
