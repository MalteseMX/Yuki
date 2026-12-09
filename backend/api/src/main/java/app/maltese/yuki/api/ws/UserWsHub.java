package app.maltese.yuki.api.ws;

import app.maltese.yuki.common.redis.RedisKeys;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Local WebSocket connection hub bridging Redis Pub/Sub user channels
 * ({@code yuki:{env}:ws:user:{userId}}) to all active device sockets connected to this API node.
 */
public final class UserWsHub {

    private static final Logger log = LoggerFactory.getLogger(UserWsHub.class);

    private final RedisKeys keys;
    private final RedisMessageListenerContainer listenerContainer;
    private final ConcurrentHashMap<UUID, Set<WebSocketSession>> sessionsByUser = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, MessageListener> listenersByUser = new ConcurrentHashMap<>();

    public UserWsHub(RedisKeys keys, RedisMessageListenerContainer listenerContainer) {
        this.keys = DomainPreconditions.requireNonNull(keys, "keys");
        this.listenerContainer = listenerContainer;
    }

    public void register(UUID userId, WebSocketSession session) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(session, "session");
        sessionsByUser.compute(userId, (uid, existing) -> {
            Set<WebSocketSession> set = existing == null ? ConcurrentHashMap.newKeySet() : existing;
            boolean firstLocal = set.isEmpty();
            set.add(session);
            if (firstLocal && listenerContainer != null) {
                MessageListener listener = (message, pattern) -> {
                    String payload = new String(message.getBody(), StandardCharsets.UTF_8);
                    deliverLocal(uid, payload);
                };
                listenersByUser.put(uid, listener);
                listenerContainer.addMessageListener(listener, new ChannelTopic(keys.wsUserChannel(uid)));
            }
            return set;
        });
    }

    public void unregister(UUID userId, WebSocketSession session) {
        if (userId == null || session == null) {
            return;
        }
        sessionsByUser.computeIfPresent(userId, (uid, set) -> {
            set.remove(session);
            if (set.isEmpty()) {
                MessageListener listener = listenersByUser.remove(uid);
                if (listener != null && listenerContainer != null) {
                    listenerContainer.removeMessageListener(listener);
                }
                return null;
            }
            return set;
        });
    }

    public void deliverLocal(UUID userId, String frameJson) {
        Set<WebSocketSession> sessions = sessionsByUser.get(userId);
        if (sessions == null || sessions.isEmpty()) {
            return;
        }
        TextMessage message = new TextMessage(frameJson);
        for (WebSocketSession session : sessions) {
            if (!session.isOpen()) {
                unregister(userId, session);
                continue;
            }
            synchronized (session) {
                try {
                    session.sendMessage(message);
                } catch (IOException ex) {
                    log.debug("Failed to deliver WS frame to session {}: {}", session.getId(), ex.getMessage());
                    unregister(userId, session);
                }
            }
        }
    }

    public int activeConnections(UUID userId) {
        Set<WebSocketSession> set = sessionsByUser.get(userId);
        return set == null ? 0 : set.size();
    }
}
