package app.maltese.yuki.agent.loop;

/**
 * Internal unchecked signal thrown during streaming or tool dispatch when a run is cancelled.
 */
public final class RunCancelledException extends RuntimeException {

    public RunCancelledException(String message) {
        super(message);
    }
}
