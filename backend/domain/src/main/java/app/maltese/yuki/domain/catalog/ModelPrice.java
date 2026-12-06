package app.maltese.yuki.domain.catalog;

import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.Money;
import app.maltese.yuki.domain.shared.TokenUsage;

import java.math.BigInteger;
import java.time.Instant;
import java.util.UUID;

/**
 * Versioned per-million-token pricing for a model in micro-USD.
 */
public record ModelPrice(
        UUID id,
        String modelName,
        long inputMicrosPer1M,
        long cachedInputMicrosPer1M,
        long outputMicrosPer1M,
        Instant effectiveFrom,
        Instant createdAt
) {

    private static final BigInteger ONE_MILLION = BigInteger.valueOf(1_000_000L);

    public ModelPrice {
        DomainPreconditions.requireNonNull(id, "id");
        DomainPreconditions.requireNonBlank(modelName, "modelName");
        DomainPreconditions.requireNonNegative(inputMicrosPer1M, "inputMicrosPer1M");
        DomainPreconditions.requireNonNegative(cachedInputMicrosPer1M, "cachedInputMicrosPer1M");
        DomainPreconditions.requireNonNegative(outputMicrosPer1M, "outputMicrosPer1M");
        DomainPreconditions.requireNonNull(effectiveFrom, "effectiveFrom");
        DomainPreconditions.requireNonNull(createdAt, "createdAt");
    }

    /**
     * Calculates exact cost in micro-USD (rounding up any fractional micro to avoid under-billing).
     */
    public Money calculateCost(TokenUsage usage) {
        DomainPreconditions.requireNonNull(usage, "usage");
        long uncachedInput = Math.max(0L, usage.inputTokens() - usage.cachedTokens());
        BigInteger totalNumerator = BigInteger.valueOf(uncachedInput).multiply(BigInteger.valueOf(inputMicrosPer1M))
                .add(BigInteger.valueOf(usage.cachedTokens()).multiply(BigInteger.valueOf(cachedInputMicrosPer1M)))
                .add(BigInteger.valueOf(usage.outputTokens()).multiply(BigInteger.valueOf(outputMicrosPer1M)));
        if (totalNumerator.signum() == 0) {
            return Money.ZERO;
        }
        BigInteger[] divRem = totalNumerator.divideAndRemainder(ONE_MILLION);
        long micros = divRem[0].longValueExact() + (divRem[1].signum() > 0 ? 1L : 0L);
        return Money.ofMicros(micros);
    }
}
