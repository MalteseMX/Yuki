package app.maltese.yuki.domain.agent;

import java.util.UUID;

/**
 * Port for publishing real-time WebSocket envelopes to all active sessions of a user
 * via Redis Pub/Sub ({@code yuki:{env}:ws:user:{userId}}).
 */
@FunctionalInterface
public interface WsEventPublisher {

    void publishToUser(UUID userId, UUID assistantId, WsEventType eventType, String dataJson);

    static WsEventPublisher noop() {
        return (userId, assistantId, eventType, dataJson) -> {
        };
    }
}
