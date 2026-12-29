package app.maltese.yuki.domain.billing;

/**
 * Domain exception raised when a credit reservation cannot proceed because the user's available
 * balance is below the required amount. Extends {@link IllegalStateException} for backwards
 * compatibility with existing callers.
 */
public final class InsufficientCreditsException extends IllegalStateException {

    private final long availableUsdMicros;
    private final long requiredUsdMicros;

    public InsufficientCreditsException(long availableUsdMicros, long requiredUsdMicros) {
        super("insufficient credits: available=" + availableUsdMicros + " required=" + requiredUsdMicros);
        this.availableUsdMicros = availableUsdMicros;
        this.requiredUsdMicros = requiredUsdMicros;
    }

    public long availableUsdMicros() {
        return availableUsdMicros;
    }

    public long requiredUsdMicros() {
        return requiredUsdMicros;
    }
}
