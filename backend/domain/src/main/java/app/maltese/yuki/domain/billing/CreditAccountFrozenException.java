package app.maltese.yuki.domain.billing;

/**
 * Domain exception raised when a billing mutation is rejected because the user's credit account
 * is frozen. Extends {@link IllegalStateException} for backwards compatibility.
 */
public final class CreditAccountFrozenException extends IllegalStateException {

    public CreditAccountFrozenException() {
        super("credit account is frozen");
    }
}
