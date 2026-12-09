package app.maltese.yuki.domain.billing;

import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.JsonObject;
import app.maltese.yuki.domain.shared.Money;

import java.time.Instant;
import java.util.UUID;

public record CreditLedgerEntry(
        long id,
        UUID userId,
        UUID assistantId,
        UUID reservationId,
        String idempotencyKey,
        CreditLedgerKind kind,
        CreditSourceType sourceType,
        String productKey,
        String reason,
        String referenceType,
        String referenceId,
        Long reversesEntryId,
        boolean billable,
        Money delta,
        Money balanceAfter,
        JsonObject usageLinesJson,
        Instant createdAt
) {

    public CreditLedgerEntry {
        DomainPreconditions.requirePositive(id, "id");
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonBlank(idempotencyKey, "idempotencyKey");
        DomainPreconditions.requireNonNull(kind, "kind");
        DomainPreconditions.requireNonNull(sourceType, "sourceType");
        productKey = productKey == null ? "" : productKey;
        reason = reason == null ? "" : reason;
        referenceType = referenceType == null ? "" : referenceType;
        referenceId = referenceId == null ? "" : referenceId;
        DomainPreconditions.requireNonNull(delta, "delta");
        DomainPreconditions.requireNonNull(balanceAfter, "balanceAfter");
        usageLinesJson = usageLinesJson == null ? JsonObject.EMPTY_ARRAY : usageLinesJson;
        DomainPreconditions.requireNonNull(createdAt, "createdAt");
    }
}
