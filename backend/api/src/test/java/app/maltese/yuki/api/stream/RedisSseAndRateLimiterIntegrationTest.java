package app.maltese.yuki.api.stream;

import app.maltese.yuki.api.ratelimit.RedisRpmTpmRateLimiter;
import app.maltese.yuki.common.redis.RedisKeys;
import app.maltese.yuki.domain.llm.RateLimitPort;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
class RedisSseAndRateLimiterIntegrationTest {

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:7-alpine"))
            .withExposedPorts(6379);

    private static LettuceConnectionFactory connectionFactory;
    private static StringRedisTemplate redis;
    private static RedisKeys keys;

    @BeforeAll
    static void initRedis() {
        RedisStandaloneConfiguration cfg = new RedisStandaloneConfiguration(
                REDIS.getHost(), REDIS.getMappedPort(6379));
        connectionFactory = new LettuceConnectionFactory(cfg);
        connectionFactory.afterPropertiesSet();
        redis = new StringRedisTemplate(connectionFactory);
        redis.afterPropertiesSet();
        keys = RedisKeys.of("it");
    }

    @AfterAll
    static void shutdownRedis() {
        if (connectionFactory != null) {
            connectionFactory.destroy();
        }
    }

    @Test
    void sseHubDeliversRealtimePubSubEventsAndResumesLosslesslyFromLastEventId() throws Exception {
        RedisStreamReader reader = new RedisStreamReader(redis);
        SseStreamHub hub = new SseStreamHub(reader, keys);

        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        container.setConnectionFactory(connectionFactory);
        container.addMessageListener(
                (msg, pat) -> hub.onRunWakeup(new String(msg.getBody(), StandardCharsets.UTF_8)),
                new ChannelTopic(keys.runWakeupChannel()));
        container.afterPropertiesSet();
        container.start();

        try {
            UUID runId = UUID.randomUUID();
            String streamKey = keys.runStream(runId);

            // Publish initial 2 frames before client 1 connects.
            appendAndWake(streamKey, runId, "run.started", "{\"step\":0}");
            appendAndWake(streamKey, runId, "run.message.delta", "{\"delta\":\"Hello \"}");

            // Client 1 reads first 2 frames then disconnects.
            List<StreamFrame> client1Frames = Collections.synchronizedList(new ArrayList<>());
            AtomicBoolean stopClient1 = new AtomicBoolean(false);
            hub.streamEvents(
                    streamKey, runId.toString(), true, null, Duration.ofSeconds(5),
                    frame -> {
                        client1Frames.add(frame);
                        if (client1Frames.size() >= 2) {
                            stopClient1.set(true);
                        }
                    },
                    null,
                    stopClient1::get);

            assertThat(client1Frames).hasSize(2);
            String resumeCursor = client1Frames.get(1).id();

            // While client is disconnected, another frame arrives.
            appendAndWake(streamKey, runId, "run.message.delta", "{\"delta\":\"Yuki\"}");

            // Client 2 reconnects with Last-Event-ID and waits for live Pub/Sub wakeup frames.
            List<StreamFrame> client2Frames = Collections.synchronizedList(new ArrayList<>());
            CountDownLatch gotThirdFrame = new CountDownLatch(1);
            CompletableFuture<Void> client2Future = CompletableFuture.runAsync(() ->
                    hub.streamEvents(
                            streamKey, runId.toString(), true, resumeCursor, Duration.ofSeconds(5),
                            frame -> {
                                client2Frames.add(frame);
                                if (client2Frames.size() == 1) {
                                    gotThirdFrame.countDown();
                                }
                            },
                            null,
                            () -> false));

            assertThat(gotThirdFrame.await(5, TimeUnit.SECONDS)).isTrue();

            // Publish live delta and terminal run.completed via Redis Stream + Pub/Sub wakeup.
            appendAndWake(streamKey, runId, "run.message.delta", "{\"delta\":\"!\"}");
            appendAndWake(streamKey, runId, "run.completed", "{\"status\":\"completed\"}");

            client2Future.get(5, TimeUnit.SECONDS);

            assertThat(client2Frames).extracting(StreamFrame::event)
                    .containsExactly("run.message.delta", "run.message.delta", "run.completed");
            assertThat(client2Frames).extracting(StreamFrame::data)
                    .containsExactly("{\"delta\":\"Yuki\"}", "{\"delta\":\"!\"}", "{\"status\":\"completed\"}");
        } finally {
            container.stop();
            hub.shutdown();
        }
    }

    @Test
    void luaRpmTpmRateLimiterExecutesAtomicallyOnRealRedis7() {
        RedisRpmTpmRateLimiter limiter = new RedisRpmTpmRateLimiter(redis, keys);
        String id = "provider-" + UUID.randomUUID();

        RateLimitPort.LimitDecision d1 = limiter.tryAcquire("provider", id, 2, 1_000L, 600L);
        assertThat(d1.allowed()).isTrue();
        assertThat(d1.remainingRpm()).isEqualTo(1L);
        assertThat(d1.remainingTpm()).isEqualTo(400L);

        // Exceeds TPM (600 + 500 > 1000) -> rejected without consuming RPM.
        RateLimitPort.LimitDecision tpmDenied = limiter.tryAcquire("provider", id, 2, 1_000L, 500L);
        assertThat(tpmDenied.allowed()).isFalse();
        assertThat(tpmDenied.retryAfterMs()).isPositive();

        // Fits within remaining TPM (600 + 300 <= 1000) and RPM (2 <= 2) -> allowed.
        RateLimitPort.LimitDecision d2 = limiter.tryAcquire("provider", id, 2, 1_000L, 300L);
        assertThat(d2.allowed()).isTrue();
        assertThat(d2.remainingRpm()).isZero();
        assertThat(d2.remainingTpm()).isEqualTo(100L);

        // Exceeds RPM (3 > 2) -> rejected.
        RateLimitPort.LimitDecision rpmDenied = limiter.tryAcquire("provider", id, 2, 1_000L, 10L);
        assertThat(rpmDenied.allowed()).isFalse();

        // Reconcile tokens down by 200 (refund unused estimated tokens) -> executes cleanly.
        limiter.reconcileTokens("provider", id, -200L);
        String tpmValue = redis.opsForValue().get(keys.tpmRateLimit("provider", id));
        assertThat(Long.parseLong(tpmValue)).isEqualTo(700L);
    }

    private void appendAndWake(String streamKey, UUID runId, String event, String data) {
        redis.opsForStream().add(MapRecord.create(streamKey, Map.of("event", event, "data", data)));
        redis.convertAndSend(keys.runWakeupChannel(), runId.toString());
    }
}
