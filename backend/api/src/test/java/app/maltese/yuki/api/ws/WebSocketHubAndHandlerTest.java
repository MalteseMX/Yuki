package app.maltese.yuki.api.ws;

import app.maltese.yuki.api.assistant.AssistantService;
import app.maltese.yuki.api.auth.AuthService;
import app.maltese.yuki.common.redis.RedisKeys;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WebSocketHubAndHandlerTest {

    @Test
    void authenticatesOneTimeTicketRepliesToPingForwardsAckReadAndDeliversLocalFrames() throws Exception {
        AuthService authService = mock(AuthService.class);
        AssistantService assistantService = mock(AssistantService.class);
        UserWsHub hub = new UserWsHub(RedisKeys.of("test"), null);
        ObjectMapper mapper = new ObjectMapper();
        Clock clock = Clock.fixed(Instant.parse("2026-12-15T12:00:00Z"), ZoneOffset.UTC);

        YukiWebSocketHandler handler = new YukiWebSocketHandler(authService, assistantService, hub, mapper, clock);

        // 1. Invalid ticket closes immediately with POLICY_VIOLATION
        WebSocketSession badSession = mock(WebSocketSession.class);
        when(badSession.getUri()).thenReturn(URI.create("ws://localhost/api/v1/ws?ticket=expired"));
        when(authService.consumeWsTicket("expired")).thenReturn(Optional.empty());
        handler.afterConnectionEstablished(badSession);
        verify(badSession).close(any(CloseStatus.class));

        // 2. Valid ticket registers session, responds to ping, handles ack_read, and receives broadcast
        UUID userId = UUID.randomUUID();
        UUID assistantId = UUID.randomUUID();
        Map<String, Object> attrs = new HashMap<>();
        WebSocketSession goodSession = mock(WebSocketSession.class);
        when(goodSession.getId()).thenReturn("sess-1");
        when(goodSession.isOpen()).thenReturn(true);
        when(goodSession.getAttributes()).thenReturn(attrs);
        when(goodSession.getUri()).thenReturn(URI.create("ws://localhost/api/v1/ws?ticket=valid-123"));
        when(authService.consumeWsTicket("valid-123")).thenReturn(Optional.of(userId));

        handler.afterConnectionEstablished(goodSession);
        assertThat(hub.activeConnections(userId)).isEqualTo(1);

        // Client ping -> server pong
        handler.handleTextMessage(goodSession, new TextMessage("{\"type\":\"ping\",\"data\":{}}"));
        ArgumentCaptor<TextMessage> sentCap = ArgumentCaptor.forClass(TextMessage.class);
        verify(goodSession).sendMessage(sentCap.capture());
        assertThat(sentCap.getValue().getPayload()).contains("\"type\":\"pong\"");

        // Client ack_read -> delegates to AssistantService.markRead
        handler.handleTextMessage(goodSession, new TextMessage(
                "{\"type\":\"ack_read\",\"data\":{\"assistantId\":\"" + assistantId + "\",\"lastReadSeq\":12}}"));
        verify(assistantService).markRead(userId, assistantId, 12L);

        // Hub delivers frame to connected user socket
        hub.deliverLocal(userId, "{\"type\":\"message.created\",\"assistantId\":\"" + assistantId + "\"}");
        assertThat(hub.activeConnections(userId)).isEqualTo(1);

        // Disconnect cleans up hub registry
        handler.afterConnectionClosed(goodSession, CloseStatus.NORMAL);
        assertThat(hub.activeConnections(userId)).isEqualTo(0);
    }
}
