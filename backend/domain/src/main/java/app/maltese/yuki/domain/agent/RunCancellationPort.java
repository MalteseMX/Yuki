package app.maltese.yuki.domain.agent;

import java.util.UUID;

/**
 * Lightweight cancellation flag shared between {@code api} and {@code worker} (e.g. Redis)
 * so an active LLM streaming step can abort promptly without coupling {@code api} to Temporal.
 */
public interface RunCancellationPort {

    void requestCancel(UUID runId);

    boolean isCancelled(UUID runId);

    void clear(UUID runId);

    static RunCancellationPort noop() {
        return new RunCancellationPort() {
            @Override
            public void requestCancel(UUID runId) {
            }

            @Override
            public boolean isCancelled(UUID runId) {
                return false;
            }

            @Override
            public void clear(UUID runId) {
            }
        };
    }
}
