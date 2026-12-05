package app.maltese.yuki.domain.shared;

/**
 * Exact micro-USD monetary value (1 USD = 1,000,000 micros).
 */
public record Money(long micros) {

    public static final long MICROS_PER_USD = 1_000_000L;
    public static final Money ZERO = new Money(0L);

    public static Money ofMicros(long micros) {
        return new Money(micros);
    }

    public static Money ofUsd(long usd) {
        return new Money(Math.multiplyExact(usd, MICROS_PER_USD));
    }

    public Money plus(Money other) {
        DomainPreconditions.requireNonNull(other, "other");
        return new Money(Math.addExact(this.micros, other.micros));
    }

    public Money minus(Money other) {
        DomainPreconditions.requireNonNull(other, "other");
        return new Money(Math.subtractExact(this.micros, other.micros));
    }

    public Money negate() {
        return new Money(Math.negateExact(this.micros));
    }

    public boolean isPositive() {
        return micros > 0;
    }

    public boolean isNegative() {
        return micros < 0;
    }
}
