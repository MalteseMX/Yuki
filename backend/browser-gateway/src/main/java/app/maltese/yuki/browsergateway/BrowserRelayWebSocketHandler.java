package app.maltese.yuki.browsergateway;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.socket.BinaryMessage;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.AbstractWebSocketHandler;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.util.UriComponentsBuilder;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;

/**
 * Stateless WebSocket relay bridging client connections ({@code /ws/rfb?ticket=...} or
 * {@code /ws/control?ticket=...}) to the browser sandbox daemon ({@code :6080}) with
 * {@code X-Yuki-Sandbox-Token} authentication.
 */
public final class BrowserRelayWebSocketHandler extends AbstractWebSocketHandler {

    public enum Mode {
        RFB("/ws/rfb"),
        CONTROL("/ws/control");

        private final String upstreamPath;

        Mode(String upstreamPath) {
            this.upstreamPath = upstreamPath;
        }

        public String upstreamPath() {
            return upstreamPath;
        }
    }

    public static final int INVALID_TICKET_CLOSE_CODE = 4401;
    public static final int UPSTREAM_ERROR_CLOSE_CODE = 4502;

    private static final Logger log = LoggerFactory.getLogger(BrowserRelayWebSocketHandler.class);
    private static final String ATTR_UPSTREAM = "yuki.browser.upstream";
    private static final String ATTR_WRITE_LOCK = "yuki.browser.writeLock";
    private static final int SEND_TIME_LIMIT_MS = 15_000;
    private static final int SEND_BUFFER_LIMIT_BYTES = 4 * 1024 * 1024;
    private static final long UPSTREAM_CONNECT_TIMEOUT_SEC = 10;

    private final Mode mode;
    private final BrowserTicketLookup ticketLookup;
    private final BrowserSessionRegistry registry;
    private final HttpClient httpClient;

    public BrowserRelayWebSocketHandler(
            Mode mode,
            BrowserTicketLookup ticketLookup,
            BrowserSessionRegistry registry,
            HttpClient httpClient) {
        this.mode = Objects.requireNonNull(mode, "mode");
        this.ticketLookup = Objects.requireNonNull(ticketLookup, "ticketLookup");
        this.registry = Objects.requireNonNull(registry, "registry");
        this.httpClient = Objects.requireNonNull(httpClient, "httpClient");
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession rawSession) throws Exception {
        String ticketToken = extractTicket(rawSession.getUri());
        Optional<ResolvedBrowserTicket> resolvedOpt = ticketLookup.resolve(ticketToken);
        if (resolvedOpt.isEmpty()) {
            rawSession.close(new CloseStatus(INVALID_TICKET_CLOSE_CODE, "invalid_or_expired_ticket"));
            return;
        }

        ResolvedBrowserTicket ticket = resolvedOpt.get();
        WebSocketSession downstream = new ConcurrentWebSocketSessionDecorator(
                rawSession, SEND_TIME_LIMIT_MS, SEND_BUFFER_LIMIT_BYTES);
        URI upstreamUri = ticket.toUpstreamWsUri(mode.upstreamPath());

        UpstreamListener listener = new UpstreamListener(rawSession.getId(), downstream);
        WebSocket upstream;
        try {
            upstream = httpClient.newWebSocketBuilder()
                    .connectTimeout(Duration.ofSeconds(UPSTREAM_CONNECT_TIMEOUT_SEC))
                    .header("e2b-traffic-access-token", ticket.trafficToken())
                    .header("X-Yuki-Sandbox-Token", ticket.trafficToken())
                    .buildAsync(upstreamUri, listener)
                    .get(UPSTREAM_CONNECT_TIMEOUT_SEC + 2, TimeUnit.SECONDS);
        } catch (Exception ex) {
            log.warn("Failed to connect upstream browser daemon uri={} assistant={} mode={}: {}",
                    upstreamUri, ticket.assistantId(), mode, ex.getMessage());
            rawSession.close(new CloseStatus(UPSTREAM_ERROR_CLOSE_CODE, "upstream_unreachable"));
            return;
        }

        rawSession.getAttributes().put(ATTR_UPSTREAM, upstream);
        rawSession.getAttributes().put(ATTR_WRITE_LOCK, new Object());
        registry.register(new BrowserSessionRegistry.ActiveRelaySession(
                rawSession.getId(),
                ticket.userId(),
                ticket.assistantId(),
                mode.name(),
                downstream,
                upstream));
        log.debug("Connected browser relay session={} assistant={} mode={} upstream={}",
                rawSession.getId(), ticket.assistantId(), mode, upstreamUri);
    }

    @Override
    protected void handleBinaryMessage(WebSocketSession session, BinaryMessage message) throws Exception {
        WebSocket upstream = (WebSocket) session.getAttributes().get(ATTR_UPSTREAM);
        Object lock = session.getAttributes().get(ATTR_WRITE_LOCK);
        if (upstream == null || lock == null) {
            return;
        }
        ByteBuffer payload = message.getPayload();
        byte[] copy = new byte[payload.remaining()];
        payload.get(copy);
        synchronized (lock) {
            upstream.sendBinary(ByteBuffer.wrap(copy), message.isLast()).join();
        }
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) throws Exception {
        WebSocket upstream = (WebSocket) session.getAttributes().get(ATTR_UPSTREAM);
        Object lock = session.getAttributes().get(ATTR_WRITE_LOCK);
        if (upstream == null || lock == null) {
            return;
        }
        synchronized (lock) {
            upstream.sendText(message.getPayload(), message.isLast()).join();
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        BrowserSessionRegistry.ActiveRelaySession active = registry.unregister(session.getId());
        if (active != null) {
            active.closeQuietly(status == null ? CloseStatus.NORMAL : status);
        } else {
            WebSocket upstream = (WebSocket) session.getAttributes().remove(ATTR_UPSTREAM);
            if (upstream != null) {
                try {
                    upstream.sendClose(WebSocket.NORMAL_CLOSURE, "downstream_closed");
                } catch (Exception ignored) {
                    upstream.abort();
                }
            }
        }
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        log.debug("Downstream browser WS transport error session={}: {}", session.getId(), exception.getMessage());
        afterConnectionClosed(session, CloseStatus.SERVER_ERROR);
    }

    private static String extractTicket(URI uri) {
        if (uri == null) {
            return null;
        }
        return UriComponentsBuilder.fromUri(uri).build().getQueryParams().getFirst("ticket");
    }

    private final class UpstreamListener implements WebSocket.Listener {

        private final String sessionId;
        private final WebSocketSession downstream;
        private final ByteArrayOutputStream binaryBuf = new ByteArrayOutputStream();
        private final StringBuilder textBuf = new StringBuilder();

        private UpstreamListener(String sessionId, WebSocketSession downstream) {
            this.sessionId = sessionId;
            this.downstream = downstream;
        }

        @Override
        public void onOpen(WebSocket webSocket) {
            webSocket.request(1);
        }

        @Override
        public CompletionStage<?> onBinary(WebSocket webSocket, ByteBuffer data, boolean last) {
            byte[] chunk = new byte[data.remaining()];
            data.get(chunk);
            binaryBuf.write(chunk, 0, chunk.length);
            if (last) {
                byte[] full = binaryBuf.toByteArray();
                binaryBuf.reset();
                sendDownstreamBinary(full);
            }
            webSocket.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            textBuf.append(data);
            if (last) {
                String full = textBuf.toString();
                textBuf.setLength(0);
                sendDownstreamText(full);
            }
            webSocket.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
            registry.unregister(sessionId);
            closeDownstreamQuietly(CloseStatus.NORMAL);
            return null;
        }

        @Override
        public void onError(WebSocket webSocket, Throwable error) {
            log.debug("Upstream browser WS error session={}: {}", sessionId, error.getMessage());
            registry.unregister(sessionId);
            closeDownstreamQuietly(new CloseStatus(UPSTREAM_ERROR_CLOSE_CODE, "upstream_error"));
        }

        private void sendDownstreamBinary(byte[] payload) {
            if (!downstream.isOpen()) {
                return;
            }
            try {
                downstream.sendMessage(new BinaryMessage(payload));
            } catch (IOException ex) {
                log.debug("Failed relaying binary frame downstream session={}: {}", sessionId, ex.getMessage());
                closeDownstreamQuietly(CloseStatus.SERVER_ERROR);
            }
        }

        private void sendDownstreamText(String payload) {
            if (!downstream.isOpen()) {
                return;
            }
            try {
                downstream.sendMessage(new TextMessage(payload));
            } catch (IOException ex) {
                log.debug("Failed relaying text frame downstream session={}: {}", sessionId, ex.getMessage());
                closeDownstreamQuietly(CloseStatus.SERVER_ERROR);
            }
        }

        private void closeDownstreamQuietly(CloseStatus status) {
            try {
                if (downstream.isOpen()) {
                    downstream.close(status);
                }
            } catch (Exception ignored) {
            }
        }
    }
}
