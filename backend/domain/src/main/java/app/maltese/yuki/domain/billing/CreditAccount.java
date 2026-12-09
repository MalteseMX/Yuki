package app.maltese.yuki.domain.billing;

import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.Money;

import java.time.Instant;
import java.util.UUID;

public record CreditAccount(
        UUID userId,
        Money balance,
        Money reserved,
        CreditAccountStatus status,
        String frozenReason,
        Instant frozenAt,
        Instant updatedAt
) {

    public CreditAccount {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(balance, "balance");
        DomainPreconditions.requireNonNull(reserved, "reserved");
        if (reserved.micros() < 0) {
            throw new IllegalArgumentException("reserved must not be negative");
        }
        DomainPreconditions.requireNonNull(status, "status");
        frozenReason = frozenReason == null ? "" : frozenReason;
        DomainPreconditions.requireNonNull(updatedAt, "updatedAt");
    }

    public boolean isFrozen() {
        return status == CreditAccountStatus.FROZEN;
    }

    public Money available() {
        return balance.minus(reserved);
    }
}
