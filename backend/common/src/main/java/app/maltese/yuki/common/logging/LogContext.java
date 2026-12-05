package app.maltese.yuki.common.logging;

import org.slf4j.MDC;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Scoped MDC fields for a request or workflow step.
 *
 * <p>Closing the scope restores previous MDC values so nested executions do not leak context.
 */
public final class LogContext implements AutoCloseable {

    private final Map<String, String> previous;

    private LogContext(Map<String, String> previous) {
        this.previous = previous;
    }

    public static LogContext open(String key, String value) {
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException("MDC key must not be blank");
        }
        return open(Map.of(key, value == null ? "" : value));
    }

    public static LogContext open(Map<String, String> fields) {
        if (fields == null) {
            throw new IllegalArgumentException("fields must not be null");
        }
        Map<String, String> previous = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : fields.entrySet()) {
            String key = entry.getKey();
            if (key == null || key.isBlank()) {
                throw new IllegalArgumentException("MDC key must not be blank");
            }
            previous.put(key, MDC.get(key));
            if (entry.getValue() == null) {
                MDC.remove(key);
            } else {
                MDC.put(key, entry.getValue());
            }
        }
        return new LogContext(previous);
    }

    @Override
    public void close() {
        for (Map.Entry<String, String> entry : previous.entrySet()) {
            if (entry.getValue() == null) {
                MDC.remove(entry.getKey());
            } else {
                MDC.put(entry.getKey(), entry.getValue());
            }
        }
    }
}
