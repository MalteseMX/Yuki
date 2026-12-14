package app.maltese.yuki.domain.admin;

import java.time.Instant;
import java.util.UUID;

public record AdminUserSummary(
        UUID id,
        String email,
        String username,
        String displayName,
        String status,
        boolean totpEnabled,
        long assistantCount,
        long balanceUsdMicros,
        long reservedUsdMicros,
        long availableUsdMicros,
        String creditStatus,
        Instant createdAt,
        Instant updatedAt
) {
}
