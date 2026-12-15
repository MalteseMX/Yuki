package app.maltese.yuki.desktopgateway;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.UUID;

/**
 * Listens on Redis Pub/Sub channel {@code yuki:{env}:desktop:evict} and immediately disconnects
 * all active RFB and control WebSocket sessions for the evicted assistant.
 */
public final class DesktopEvictSubscriber implements MessageListener {

    private static final Logger log = LoggerFactory.getLogger(DesktopEvictSubscriber.class);

    private final DesktopSessionRegistry registry;
    private final ObjectMapper mapper;

    public DesktopEvictSubscriber(DesktopSessionRegistry registry, ObjectMapper mapper) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
    }

    @Override
    public void onMessage(Message message, byte[] pattern) {
        if (message == null || message.getBody() == null) {
            return;
        }
        String payload = new String(message.getBody(), StandardCharsets.UTF_8).trim();
        if (payload.isEmpty()) {
            return;
        }
        try {
            JsonNode root = mapper.readTree(payload);
            String assistantIdStr = root.path("assistantId").asString("");
            String reason = root.path("reason").asString("desktop_evicted");
            if (assistantIdStr.isBlank()) {
                return;
            }
            UUID assistantId = UUID.fromString(assistantIdStr);
            registry.evictAssistant(assistantId, reason);
        } catch (RuntimeException ex) {
            log.warn("Ignoring malformed desktop eviction message '{}': {}", payload, ex.getMessage());
        }
    }
}
