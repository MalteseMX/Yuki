package app.maltese.yuki.api.ws;

import app.maltese.yuki.api.auth.AuthService;
import app.maltese.yuki.api.auth.JwtService;
import app.maltese.yuki.api.auth.PasswordHasher;
import app.maltese.yuki.runtime.ratelimit.RedisRpmTpmRateLimiter;
import app.maltese.yuki.runtime.stream.RedisWsEventPublisher;
import app.maltese.yuki.common.redis.RedisKeys;
import app.maltese.yuki.domain.agent.WsEventType;
import app.maltese.yuki.domain.llm.RateLimitPort;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Testcontainers
class RedisWsPubSubAndTicketIntegrationTest {

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine")
            .withExposedPorts(6379);

    private static LettuceConnectionFactory connectionFactory;
    private static StringRedisTemplate redis;
    private static RedisMessageListenerContainer listenerContainer;

    @BeforeAll
    static void startRedis() {
        RedisStandaloneConfiguration cfg = new RedisStandaloneConfiguration(
                REDIS.getHost(), REDIS.getMappedPort(6379));
        connectionFactory = new LettuceConnectionFactory(cfg);
        connectionFactory.afterPropertiesSet();
        redis = new StringRedisTemplate(connectionFactory);
        redis.afterPropertiesSet();

        listenerContainer = new RedisMessageListenerContainer();
        listenerContainer.setConnectionFactory(connectionFactory);
        listenerContainer.afterPropertiesSet();
        listenerContainer.start();
    }

    @AfterAll
    static void stopRedis() {
        if (listenerContainer != null) {
            listenerContainer.stop();
        }
        if (connectionFactory != null) {
            connectionFactory.destroy();
        }
    }

    @Test
    void wsTicketIsOneTimeUsePubSubFansOutToLocalSessionAndRateLimiterWorks() throws Exception {
        RedisKeys keys = RedisKeys.of("itest");
        ObjectMapper mapper = new ObjectMapper();
        Clock clock = Clock.systemUTC();

        // 1. One-time WS ticket in real Redis
        JwtService jwt = new JwtService(
                "0123456789abcdef0123456789abcdef0123456789abcdef",
                Duration.ofMinutes(15), Duration.ofDays(7), mapper, clock);
        AuthService auth = new AuthService(
                null, null, null, null, null, new PasswordHasher(),
                jwt, null, redis, keys, mapper, clock);

        UUID userId = UUID.randomUUID();
        UUID assistantId = UUID.randomUUID();

        AuthService.WsTicketView ticket = auth.issueWsTicket(userId);
        assertThat(ticket.ticket()).isNotBlank();
        assertThat(auth.consumeWsTicket(ticket.ticket())).isEqualTo(Optional.of(userId));
        // Second consumption must fail (one-time use)
        assertThat(auth.consumeWsTicket(ticket.ticket())).isEmpty();

        // 2. Real Redis Pub/Sub fan-out through UserWsHub to local WebSocketSession
        UserWsHub hub = new UserWsHub(keys, listenerContainer);
        CountDownLatch delivered = new CountDownLatch(1);
        AtomicReference<String> receivedPayload = new AtomicReference<>();

        WebSocketSession session = mock(WebSocketSession.class);
        when(session.getId()).thenReturn("it-sess-1");
        when(session.isOpen()).thenReturn(true);
        doAnswer(inv -> {
            TextMessage msg = inv.getArgument(0);
            receivedPayload.set(msg.getPayload());
            delivered.countDown();
            return null;
        }).when(session).sendMessage(any(TextMessage.class));

        hub.register(userId, session);
        // Brief pause for Redis SUBSCRIBE ack before publishing
        Thread.sleep(150);

        RedisWsEventPublisher publisher = new RedisWsEventPublisher(redis, keys, mapper, clock);
        publisher.publishToUser(userId, assistantId, WsEventType.MESSAGE_CREATED,
                "{\"assistantId\":\"" + assistantId + "\",\"contentText\":\"Hello over Redis Pub/Sub\"}");

        assertThat(delivered.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(receivedPayload.get())
                .contains("\"type\":\"message.created\"")
                .contains("\"assistantId\":\"" + assistantId + "\"")
                .contains("Hello over Redis Pub/Sub");

        hub.unregister(userId, session);
        assertThat(hub.activeConnections(userId)).isZero();

        // 3. Redis Lua RPM/TPM sliding-window rate limiter against real Redis 7
        RedisRpmTpmRateLimiter limiter = new RedisRpmTpmRateLimiter(redis, keys);
        RateLimitPort.LimitDecision first = limiter.tryAcquire("provider", "p-itest", 2, 10_000L, 4_000L);
        assertThat(first.allowed()).isTrue();
        RateLimitPort.LimitDecision second = limiter.tryAcquire("provider", "p-itest", 2, 10_000L, 4_000L);
        assertThat(second.allowed()).isTrue();
        RateLimitPort.LimitDecision third = limiter.tryAcquire("provider", "p-itest", 2, 10_000L, 4_000L);
        assertThat(third.allowed()).isFalse();
    }
}
