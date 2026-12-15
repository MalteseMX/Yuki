package app.maltese.yuki.desktopgateway;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.connection.DefaultMessage;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(
        classes = {YukiDesktopGatewayApplication.class, DesktopGatewayRelayTest.TestConfig.class},
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "yuki.desktop-gateway.redis-evict.enabled=false"
        }
)
class DesktopGatewayRelayTest {

    private static final String EXPECTED_TOKEN = "sandbox-secret-token";
    private static final Map<String, ResolvedDesktopTicket> TICKETS = new ConcurrentHashMap<>();
    private static final AtomicReference<String> LAST_UPSTREAM_AUTH = new AtomicReference<>("");

    private static ServerSocket upstreamServer;
    private static ExecutorService upstreamPool;

    @LocalServerPort
    private int port;

    @Autowired
    private DesktopSessionRegistry sessionRegistry;

    @Autowired
    private DesktopEvictSubscriber evictSubscriber;

    @TestConfiguration
    static class TestConfig {
        @Bean
        @Primary
        DesktopTicketLookup testTicketLookup() {
            return token -> Optional.ofNullable(token == null ? null : TICKETS.get(token));
        }
    }

    @BeforeAll
    static void startMockDaemon() throws Exception {
        upstreamServer = new ServerSocket(0, 16, InetAddress.getLoopbackAddress());
        upstreamPool = Executors.newCachedThreadPool();
        upstreamPool.submit(() -> {
            while (!upstreamServer.isClosed()) {
                try {
                    Socket s = upstreamServer.accept();
                    upstreamPool.submit(() -> handleUpstreamClient(s));
                } catch (IOException ignored) {
                    break;
                }
            }
        });
    }

    @AfterAll
    static void stopMockDaemon() throws Exception {
        if (upstreamServer != null) {
            upstreamServer.close();
        }
        if (upstreamPool != null) {
            upstreamPool.shutdownNow();
        }
    }

    @Test
    void relaysRfbAndControlAndEvictsOnPubSubMessage() throws Exception {
        HttpClient client = HttpClient.newHttpClient();

        // 1. /healthz
        HttpResponse<String> health = client.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/healthz")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, health.statusCode());
        assertTrue(health.body().contains("\"status\":\"ok\""));

        // 2. Invalid ticket gets rejected with 4401
        CompletableFuture<Integer> badCloseCode = new CompletableFuture<>();
        client.newWebSocketBuilder()
                .buildAsync(URI.create("ws://127.0.0.1:" + port + "/ws/rfb?ticket=bad-ticket"), new WebSocket.Listener() {
                    @Override
                    public CompletionStage<?> onClose(WebSocket ws, int statusCode, String reason) {
                        badCloseCode.complete(statusCode);
                        return null;
                    }
                }).get(5, TimeUnit.SECONDS);
        assertEquals(DesktopRelayWebSocketHandler.INVALID_TICKET_CLOSE_CODE, badCloseCode.get(5, TimeUnit.SECONDS));

        // 3. Register valid ticket pointing to local mock sandbox daemon
        UUID userId = UUID.randomUUID();
        UUID assistantId = UUID.randomUUID();
        UUID sandboxId = UUID.randomUUID();
        String ticketToken = "valid-ticket-" + UUID.randomUUID();
        TICKETS.put(ticketToken, new ResolvedDesktopTicket(
                ticketToken,
                userId,
                assistantId,
                sandboxId,
                "sbx-test",
                "http://127.0.0.1:" + upstreamServer.getLocalPort(),
                EXPECTED_TOKEN,
                Instant.now().plusSeconds(300)));

        // 4. Connect RFB binary relay
        CompletableFuture<byte[]> rfbReceived = new CompletableFuture<>();
        CompletableFuture<Integer> rfbClosedCode = new CompletableFuture<>();
        WebSocket rfbWs = client.newWebSocketBuilder()
                .buildAsync(URI.create("ws://127.0.0.1:" + port + "/ws/rfb?ticket=" + ticketToken), new WebSocket.Listener() {
                    @Override
                    public CompletionStage<?> onBinary(WebSocket ws, ByteBuffer data, boolean last) {
                        byte[] bytes = new byte[data.remaining()];
                        data.get(bytes);
                        rfbReceived.complete(bytes);
                        ws.request(1);
                        return null;
                    }

                    @Override
                    public CompletionStage<?> onClose(WebSocket ws, int statusCode, String reason) {
                        rfbClosedCode.complete(statusCode);
                        return null;
                    }
                }).get(5, TimeUnit.SECONDS);

        byte[] rfbHello = "RFB 003.008\n".getBytes(StandardCharsets.US_ASCII);
        rfbWs.sendBinary(ByteBuffer.wrap(rfbHello), true).get(5, TimeUnit.SECONDS);
        assertArrayEquals(rfbHello, rfbReceived.get(5, TimeUnit.SECONDS));
        assertEquals(EXPECTED_TOKEN, LAST_UPSTREAM_AUTH.get());

        // 5. Connect Control JSON relay
        CompletableFuture<String> controlReceived = new CompletableFuture<>();
        CompletableFuture<Integer> controlClosedCode = new CompletableFuture<>();
        WebSocket controlWs = client.newWebSocketBuilder()
                .buildAsync(URI.create("ws://127.0.0.1:" + port + "/ws/control?ticket=" + ticketToken), new WebSocket.Listener() {
                    @Override
                    public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
                        controlReceived.complete(data.toString());
                        ws.request(1);
                        return null;
                    }

                    @Override
                    public CompletionStage<?> onClose(WebSocket ws, int statusCode, String reason) {
                        controlClosedCode.complete(statusCode);
                        return null;
                    }
                }).get(5, TimeUnit.SECONDS);

        controlWs.sendText("{\"type\":\"ping\"}", true).get(5, TimeUnit.SECONDS);
        assertTrue(controlReceived.get(5, TimeUnit.SECONDS).contains("\"pong\""));
        assertEquals(2, sessionRegistry.activeSessionCount());

        // 6. Trigger eviction via Redis Pub/Sub subscriber and confirm instant disconnect (code 4001)
        String evictJson = "{\"userId\":\"" + userId + "\",\"assistantId\":\"" + assistantId + "\",\"reason\":\"desktop_paused\"}";
        evictSubscriber.onMessage(new DefaultMessage(
                "yuki:dev:desktop:evict".getBytes(StandardCharsets.UTF_8),
                evictJson.getBytes(StandardCharsets.UTF_8)), null);

        assertEquals(DesktopSessionRegistry.EVICT_CLOSE_CODE, rfbClosedCode.get(5, TimeUnit.SECONDS));
        assertEquals(DesktopSessionRegistry.EVICT_CLOSE_CODE, controlClosedCode.get(5, TimeUnit.SECONDS));
        assertEquals(0, sessionRegistry.activeSessionCount());
    }

    private static void handleUpstreamClient(Socket socket) {
        try (socket) {
            InputStream in = new BufferedInputStream(socket.getInputStream());
            OutputStream out = socket.getOutputStream();

            String requestLine = readLineRaw(in);
            if (requestLine == null) {
                return;
            }
            String path = requestLine.split(" ")[1];
            String wsKey = null;
            String authToken = "";
            String line;
            while ((line = readLineRaw(in)) != null && !line.isEmpty()) {
                int colon = line.indexOf(':');
                if (colon > 0) {
                    String name = line.substring(0, colon).trim().toLowerCase();
                    String val = line.substring(colon + 1).trim();
                    if (name.equals("sec-websocket-key")) {
                        wsKey = val;
                    } else if (name.equals("x-yuki-sandbox-token")) {
                        authToken = val;
                    }
                }
            }
            LAST_UPSTREAM_AUTH.set(authToken);
            if (!EXPECTED_TOKEN.equals(authToken) || wsKey == null) {
                out.write("HTTP/1.1 401 Unauthorized\r\nContent-Length: 0\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                out.flush();
                return;
            }
            MessageDigest sha1 = MessageDigest.getInstance("SHA-1");
            String accept = Base64.getEncoder().encodeToString(
                    sha1.digest((wsKey + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").getBytes(StandardCharsets.US_ASCII)));
            String handshake = "HTTP/1.1 101 Switching Protocols\r\n"
                    + "Upgrade: websocket\r\n"
                    + "Connection: Upgrade\r\n"
                    + "Sec-WebSocket-Accept: " + accept + "\r\n\r\n";
            out.write(handshake.getBytes(StandardCharsets.US_ASCII));
            out.flush();

            while (true) {
                int b0 = in.read();
                if (b0 < 0) {
                    break;
                }
                int b1 = in.read();
                if (b1 < 0) {
                    break;
                }
                int opcode = b0 & 0x0F;
                boolean masked = (b1 & 0x80) != 0;
                int len = b1 & 0x7F;
                if (len == 126) {
                    len = ((in.read() & 0xFF) << 8) | (in.read() & 0xFF);
                }
                byte[] mask = new byte[4];
                if (masked) {
                    readFully(in, mask);
                }
                byte[] payload = new byte[len];
                readFully(in, payload);
                if (masked) {
                    for (int i = 0; i < len; i++) {
                        payload[i] = (byte) (payload[i] ^ mask[i % 4]);
                    }
                }
                if (opcode == 0x8) {
                    break;
                } else if (opcode == 0x2 && path.startsWith("/ws/rfb")) {
                    writeUnmaskedFrame(out, 0x2, payload);
                } else if (opcode == 0x1 && path.startsWith("/ws/control")) {
                    String text = new String(payload, StandardCharsets.UTF_8);
                    if (text.contains("ping")) {
                        writeUnmaskedFrame(out, 0x1, "{\"type\":\"pong\"}".getBytes(StandardCharsets.UTF_8));
                    }
                }
            }
        } catch (Exception ignored) {
        }
    }

    private static String readLineRaw(InputStream in) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        int prev = -1;
        int cur;
        while ((cur = in.read()) != -1) {
            if (cur == '\n' && prev == '\r') {
                byte[] bytes = baos.toByteArray();
                return new String(bytes, 0, bytes.length - 1, StandardCharsets.ISO_8859_1);
            }
            baos.write(cur);
            prev = cur;
        }
        return baos.size() == 0 ? null : baos.toString(StandardCharsets.ISO_8859_1);
    }

    private static void readFully(InputStream in, byte[] dst) throws IOException {
        int off = 0;
        while (off < dst.length) {
            int n = in.read(dst, off, dst.length - off);
            if (n < 0) {
                throw new IOException("EOF");
            }
            off += n;
        }
    }

    private static void writeUnmaskedFrame(OutputStream out, int opcode, byte[] payload) throws IOException {
        out.write(0x80 | (opcode & 0x0F));
        if (payload.length < 126) {
            out.write(payload.length);
        } else {
            out.write(126);
            out.write((payload.length >> 8) & 0xFF);
            out.write(payload.length & 0xFF);
        }
        out.write(payload);
        out.flush();
    }
}
