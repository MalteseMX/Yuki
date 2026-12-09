package app.maltese.yuki.domain.billing;

import app.maltese.yuki.domain.shared.Money;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * TCC micro-USD credit account and immutable ledger repository.
 */
public interface CreditRepository {

    CreditAccount ensureAccount(UUID userId);

    Optional<CreditAccount> findAccount(UUID userId);

    /**
     * Appends an immutable signed ledger delta (e.g. grant, top-up, adjustment, or reversal).
     */
    CreditAccount adjust(
            UUID userId,
            UUID assistantId,
            String idempotencyKey,
            CreditLedgerKind kind,
            CreditSourceType sourceType,
            String productKey,
            String reason,
            Money delta,
            String usageLinesJson);

    /**
     * TCC Try: atomically freezes {@code amount} from available balance under row lock.
     */
    CreditReservation reserve(
            UUID userId,
            UUID assistantId,
            String idempotencyKey,
            UUID runId,
            CreditSourceType sourceType,
            Money amount,
            Instant expiresAt);

    /**
     * TCC Confirm: settles actual cost (refunding unused reserved amount) and writes an immutable ledger entry.
     */
    CreditReservation settle(
            UUID reservationId,
            String idempotencyKey,
            CreditSourceType sourceType,
            String productKey,
            String reason,
            boolean billable,
            Money actualCost,
            String usageLinesJson);

    /**
     * TCC Cancel: releases a reserved hold when an upstream request fails before billing.
     */
    CreditReservation release(UUID reservationId);

    /**
     * Reconciles and releases expired reservations past {@code now}.
     */
    int releaseExpiredReservations(Instant now, int batchLimit);

    List<CreditLedgerEntry> listLedger(UUID userId, CreditSourceType sourceFilter, Long beforeId, int limit);
}
