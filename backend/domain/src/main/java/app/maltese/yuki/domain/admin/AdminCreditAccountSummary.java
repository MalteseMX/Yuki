package app.maltese.yuki.domain.admin;

import java.time.Instant;
import java.util.UUID;

public record AdminCreditAccountSummary(
        UUID userId,
        String email,
        String username,
        String displayName,
        long balanceUsdMicros,
        long reservedUsdMicros,
        long availableUsdMicros,
        String status,
        String frozenReason,
        Instant frozenAt,
        Instant updatedAt
) {
}
