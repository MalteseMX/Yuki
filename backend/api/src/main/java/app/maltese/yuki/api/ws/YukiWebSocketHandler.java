package app.maltese.yuki.api.ws;

import app.maltese.yuki.api.assistant.AssistantService;
import app.maltese.yuki.api.auth.AuthService;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * WebSocket endpoint handler for {@code /api/v1/ws?ticket=...}.
 * Authenticates connections with a single-use 60-second Redis ticket and processes
 * client {@code ping} and {@code ack_read} frames.
 */
public final class YukiWebSocketHandler extends TextWebSocketHandler {

    private static final Logger log = LoggerFactory.getLogger(YukiWebSocketHandler.class);
    private static final String ATTR_USER_ID = "yuki.userId";

    private final AuthService authService;
    private final AssistantService assistantService;
    private final UserWsHub hub;
    private final ObjectMapper mapper;
    private final Clock clock;

    public YukiWebSocketHandler(
            AuthService authService,
            AssistantService assistantService,
            UserWsHub hub,
            ObjectMapper mapper,
            Clock clock) {
        this.authService = DomainPreconditions.requireNonNull(authService, "authService");
        this.assistantService = DomainPreconditions.requireNonNull(assistantService, "assistantService");
        this.hub = DomainPreconditions.requireNonNull(hub, "hub");
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws Exception {
        String ticket = extractTicket(session.getUri());
        Optional<UUID> userIdOpt = ticket == null ? Optional.empty() : authService.consumeWsTicket(ticket);
        if (userIdOpt.isEmpty()) {
            session.close(CloseStatus.POLICY_VIOLATION.withReason("invalid_or_expired_ticket"));
            return;
        }
        UUID userId = userIdOpt.get();
        session.getAttributes().put(ATTR_USER_ID, userId);
        hub.register(userId, session);
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        UUID userId = (UUID) session.getAttributes().get(ATTR_USER_ID);
        if (userId == null) {
            return;
        }
        try {
            JsonNode root = mapper.readTree(message.getPayload());
            String type = root.has("type") && !root.get("type").isNull() ? root.get("type").asString() : "";
            switch (type) {
                case "ping" -> sendPong(session);
                case "ack_read" -> handleAckRead(userId, root.get("data"));
                default -> log.debug("Ignoring unknown client WS frame type '{}'", type);
            }
        } catch (Exception ex) {
            log.debug("Malformed client WS frame from user {}: {}", userId, ex.getMessage());
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        UUID userId = (UUID) session.getAttributes().get(ATTR_USER_ID);
        if (userId != null) {
            hub.unregister(userId, session);
        }
    }

    private void sendPong(WebSocketSession session) throws IOException {
        Map<String, Object> pong = new LinkedHashMap<>();
        pong.put("type", "pong");
        pong.put("ts", clock.instant().toString());
        pong.put("data", Map.of());
        synchronized (session) {
            if (session.isOpen()) {
                session.sendMessage(new TextMessage(mapper.writeValueAsString(pong)));
            }
        }
    }

    private void handleAckRead(UUID userId, JsonNode data) {
        if (data == null || data.isNull()) {
            return;
        }
        JsonNode aidNode = data.has("assistantId") ? data.get("assistantId") : data.get("assistant_id");
        JsonNode seqNode = data.has("lastReadSeq") ? data.get("lastReadSeq") : data.get("last_read_seq");
        if (aidNode == null || aidNode.isNull() || seqNode == null || !seqNode.isNumber()) {
            return;
        }
        UUID assistantId = UUID.fromString(aidNode.asString());
        long lastReadSeq = seqNode.asLong();
        assistantService.markRead(userId, assistantId, lastReadSeq);
    }

    private static String extractTicket(URI uri) {
        if (uri == null) {
            return null;
        }
        String ticket = UriComponentsBuilder.fromUri(uri).build().getQueryParams().getFirst("ticket");
        return (ticket == null || ticket.isBlank()) ? null : ticket.trim();
    }
}
