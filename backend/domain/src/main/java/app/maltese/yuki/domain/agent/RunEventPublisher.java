package app.maltese.yuki.domain.agent;

import java.util.UUID;

/**
 * Port for publishing streaming SSE events to Redis Streams and waking up subscribed API nodes.
 */
public interface RunEventPublisher {

    /**
     * Publishes an event onto {@code yuki:stream:run:{runId}} and returns the stream entry ID.
     */
    String publishRunEvent(UUID runId, RunEventType eventType, String dataJson);

    /**
     * Publishes a user-global notification onto {@code yuki:stream:user:{userId}}.
     */
    String publishUserEvent(UUID userId, RunEventType eventType, String dataJson);

    static RunEventPublisher noop() {
        return new RunEventPublisher() {
            @Override
            public String publishRunEvent(UUID runId, RunEventType eventType, String dataJson) {
                return "0-0";
            }

            @Override
            public String publishUserEvent(UUID userId, RunEventType eventType, String dataJson) {
                return "0-0";
            }
        };
    }
}
