package app.maltese.yuki.domain.billing;

import app.maltese.yuki.domain.catalog.ModelCatalogRepository;
import app.maltese.yuki.domain.catalog.ModelPrice;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.Money;
import app.maltese.yuki.domain.shared.TokenUsage;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Domain service orchestrating TCC credit reservations, exact micro-USD settlement, and manual adjustments.
 */
public final class CreditService {

    public static final Duration DEFAULT_RESERVATION_TTL = Duration.ofMinutes(15);
    private static final long MIN_RESERVE_MICROS = 1_000L; // $0.001 minimum safety hold

    private final CreditRepository credits;
    private final ModelCatalogRepository catalog;
    private final Clock clock;
    private final Duration reservationTtl;

    public CreditService(CreditRepository credits, ModelCatalogRepository catalog) {
        this(credits, catalog, Clock.systemUTC(), DEFAULT_RESERVATION_TTL);
    }

    public CreditService(CreditRepository credits, ModelCatalogRepository catalog, Clock clock, Duration reservationTtl) {
        this.credits = DomainPreconditions.requireNonNull(credits, "credits");
        this.catalog = DomainPreconditions.requireNonNull(catalog, "catalog");
        this.clock = clock == null ? Clock.systemUTC() : clock;
        this.reservationTtl = reservationTtl == null ? DEFAULT_RESERVATION_TTL : reservationTtl;
    }

    public CreditAccount getOrCreateAccount(UUID userId) {
        return credits.ensureAccount(userId);
    }

    public CreditAccount adjust(
            UUID userId,
            String idempotencyKey,
            CreditLedgerKind kind,
            String reason,
            Money delta,
            String usageLinesJson) {
        return credits.adjust(
                userId,
                null,
                idempotencyKey,
                kind,
                CreditSourceType.ADJUSTMENT,
                "admin_adjustment",
                reason,
                delta,
                usageLinesJson);
    }

    public Money estimateCost(String modelName, long estimatedInputTokens, long estimatedOutputTokens) {
        Optional<ModelPrice> price = catalog.findActivePrice(modelName, clock.instant());
        if (price.isEmpty()) {
            return Money.ofMicros(MIN_RESERVE_MICROS);
        }
        Money calculated = price.get().calculateCost(
                new TokenUsage(Math.max(0L, estimatedInputTokens), 0L, Math.max(0L, estimatedOutputTokens), 0L));
        return calculated.micros() < MIN_RESERVE_MICROS ? Money.ofMicros(MIN_RESERVE_MICROS) : calculated;
    }

    public Money calculateActualCost(String modelName, TokenUsage usage) {
        Optional<ModelPrice> price = catalog.findActivePrice(modelName, clock.instant());
        return price.map(p -> p.calculateCost(usage)).orElse(Money.ZERO);
    }

    public CreditReservation reserveForLlm(
            UUID userId,
            UUID assistantId,
            String idempotencyKey,
            UUID runId,
            String modelName,
            long estimatedInputTokens,
            long estimatedOutputTokens) {
        Money hold = estimateCost(modelName, estimatedInputTokens, estimatedOutputTokens);
        Instant expiresAt = clock.instant().plus(reservationTtl);
        return credits.reserve(userId, assistantId, idempotencyKey, runId, CreditSourceType.LLM, hold, expiresAt);
    }

    public CreditReservation settleLlm(
            UUID reservationId,
            String idempotencyKey,
            String billingReason,
            String modelName,
            TokenUsage usage,
            String usageLinesJson) {
        Money actual = calculateActualCost(modelName, usage);
        return credits.settle(
                reservationId,
                idempotencyKey,
                CreditSourceType.LLM,
                modelName,
                billingReason,
                true,
                actual,
                usageLinesJson);
    }

    public CreditReservation releaseReservation(UUID reservationId) {
        return credits.release(reservationId);
    }

    /**
     * Records browser sandbox runtime seconds in the immutable credit ledger under
     * {@link CreditSourceType#SANDBOX} using an idempotency key to avoid duplicate billing.
     */
    public CreditAccount recordSandboxUsage(
            UUID userId,
            UUID assistantId,
            String idempotencyKey,
            long sandboxSeconds,
            String reason) {
        long safeSeconds = Math.max(0L, sandboxSeconds);
        String usageLinesJson = "[{\"metric\":\"sandbox_seconds\",\"qty\":" + safeSeconds + "}]";
        return credits.adjust(
                userId,
                assistantId,
                idempotencyKey,
                CreditLedgerKind.USAGE,
                CreditSourceType.SANDBOX,
                "browser_sandbox",
                reason == null ? "browser_sandbox_usage" : reason,
                Money.ZERO,
                usageLinesJson);
    }
}
