package app.maltese.yuki.browsergateway;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketSession;

import java.net.http.WebSocket;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Tracks live client-to-sandbox WebSocket relay pairs on this stateless gateway node
 * so Redis Pub/Sub eviction events can disconnect every RFB/Control socket for an assistant immediately.
 */
public final class BrowserSessionRegistry {

    public static final int EVICT_CLOSE_CODE = 4001;

    private static final Logger log = LoggerFactory.getLogger(BrowserSessionRegistry.class);

    public record ActiveRelaySession(
            String sessionId,
            UUID userId,
            UUID assistantId,
            String mode,
            WebSocketSession downstream,
            WebSocket upstream
    ) {
        public void closeQuietly(CloseStatus status) {
            try {
                if (downstream != null && downstream.isOpen()) {
                    downstream.close(status);
                }
            } catch (Exception ignored) {
            }
            try {
                if (upstream != null) {
                    upstream.sendClose(WebSocket.NORMAL_CLOSURE, status.getReason() == null ? "closed" : status.getReason());
                }
            } catch (Exception ignored) {
                try {
                    upstream.abort();
                } catch (Exception ignored2) {
                }
            }
        }
    }

    private final ConcurrentHashMap<String, ActiveRelaySession> bySessionId = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Set<String>> sessionIdsByAssistant = new ConcurrentHashMap<>();

    public void register(ActiveRelaySession active) {
        bySessionId.put(active.sessionId(), active);
        sessionIdsByAssistant
                .computeIfAbsent(active.assistantId(), id -> ConcurrentHashMap.newKeySet())
                .add(active.sessionId());
    }

    public ActiveRelaySession unregister(String sessionId) {
        if (sessionId == null) {
            return null;
        }
        ActiveRelaySession removed = bySessionId.remove(sessionId);
        if (removed != null) {
            sessionIdsByAssistant.computeIfPresent(removed.assistantId(), (id, set) -> {
                set.remove(sessionId);
                return set.isEmpty() ? null : set;
            });
        }
        return removed;
    }

    public int evictAssistant(UUID assistantId, String reason) {
        if (assistantId == null) {
            return 0;
        }
        Set<String> ids = sessionIdsByAssistant.remove(assistantId);
        if (ids == null || ids.isEmpty()) {
            return 0;
        }
        String safeReason = (reason == null || reason.isBlank()) ? "browser_evicted" : reason.trim();
        if (safeReason.length() > 100) {
            safeReason = safeReason.substring(0, 100);
        }
        CloseStatus status = new CloseStatus(EVICT_CLOSE_CODE, safeReason);
        AtomicInteger closed = new AtomicInteger();
        for (String id : ids) {
            ActiveRelaySession session = bySessionId.remove(id);
            if (session != null) {
                session.closeQuietly(status);
                closed.incrementAndGet();
            }
        }
        if (closed.get() > 0) {
            log.info("Evicted {} browser WebSocket relay session(s) for assistant={} reason={}",
                    closed.get(), assistantId, safeReason);
        }
        return closed.get();
    }

    public int activeSessionCount() {
        return bySessionId.size();
    }
}
