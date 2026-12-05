package app.maltese.yuki.domain.billing;

import app.maltese.yuki.domain.shared.Money;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * TCC micro-USD credit account and immutable ledger repository.
 */
public interface CreditRepository {

    CreditAccount ensureAccount(UUID userId);

    Optional<CreditAccount> findAccount(UUID userId);

    /**
     * Appends an immutable signed ledger delta (e.g. top-up or manual adjustment).
     */
    CreditAccount adjust(UUID userId, String idempotencyKey, String category, String source, Money delta, String metadataJson);

    /**
     * TCC Try: atomically freezes {@code amount} from available balance under row lock.
     */
    CreditReservation reserve(UUID userId, String idempotencyKey, UUID runId, String source, Money amount, Instant expiresAt);

    /**
     * TCC Confirm: settles actual cost (refunding unused reserved amount) and writes an immutable ledger entry.
     */
    CreditReservation settle(UUID reservationId, String idempotencyKey, String category, String source, boolean billable, Money actualCost, String metadataJson);

    /**
     * TCC Cancel: releases a reserved hold when an upstream request fails before billing.
     */
    CreditReservation release(UUID reservationId);

    /**
     * Reconciles and releases expired reservations past {@code now}.
     */
    int releaseExpiredReservations(Instant now, int batchLimit);
}
