package app.maltese.yuki.worker.messaging;

import app.maltese.yuki.common.redis.RedisKeys;
import app.maltese.yuki.domain.account.UserDeviceRepository;
import app.maltese.yuki.domain.assistant.AssistantRepository;
import app.maltese.yuki.domain.telemetry.TelemetryBatchSink;
import app.maltese.yuki.worker.dispatch.AssistantDispatchConsumer;
import app.maltese.yuki.worker.dispatch.AssistantWorkflowDispatcher;
import app.maltese.yuki.worker.push.PushDeliveryClient;
import app.maltese.yuki.worker.push.PushOutboundConsumer;
import app.maltese.yuki.worker.schedule.ScheduleSyncPort;
import app.maltese.yuki.worker.telemetry.ClickHouseTelemetrySinkConsumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class KafkaDeadLetterDeliveryTest {

    @ParameterizedTest
    @ValueSource(strings = {"dispatch", "push", "telemetry"})
    void waitsForBrokerAcknowledgementBeforeReturning(String type) throws Exception {
        CompletableFuture<SendResult<String, String>> acknowledgement = new CompletableFuture<>();
        CountDownLatch sent = new CountDownLatch(1);
        Runnable listener = listener(type, acknowledgement, sent);
        CompletableFuture<Void> processing = CompletableFuture.runAsync(listener);
        try {
            assertThat(sent.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(processing).isNotDone();
            acknowledgement.complete(null);
            processing.get(5, TimeUnit.SECONDS);
        } finally {
            acknowledgement.complete(null);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"dispatch", "push", "telemetry"})
    void propagatesAsynchronousDeliveryFailureForConsumerRetry(String type) {
        CompletableFuture<SendResult<String, String>> acknowledgement =
                CompletableFuture.failedFuture(new IllegalStateException("broker unavailable"));
        Runnable listener = listener(type, acknowledgement, new CountDownLatch(1));
        assertThatThrownBy(listener::run).hasRootCauseMessage("broker unavailable");
    }

    @SuppressWarnings("unchecked")
    private Runnable listener(String type, CompletableFuture<SendResult<String, String>> acknowledgement,
                              CountDownLatch sent) {
        KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
        when(kafka.send(any(ProducerRecord.class))).thenAnswer(invocation -> {
            sent.countDown();
            return acknowledgement;
        });
        when(kafka.send(anyString(), anyString(), anyString())).thenAnswer(invocation -> {
            sent.countDown();
            return acknowledgement;
        });
        ObjectMapper mapper = new ObjectMapper();
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        RedisKeys keys = RedisKeys.of("test");
        ConsumerRecord<String, String> record = new ConsumerRecord<>(type, 0, 0, "key", "{invalid");
        return switch (type) {
            case "dispatch" -> {
                AssistantDispatchConsumer consumer = new AssistantDispatchConsumer(
                        mock(AssistantWorkflowDispatcher.class), ScheduleSyncPort.noop(), redis, keys, kafka, mapper);
                yield () -> consumer.onRecord(record);
            }
            case "push" -> {
                PushOutboundConsumer consumer = new PushOutboundConsumer(
                        mock(UserDeviceRepository.class), mock(AssistantRepository.class),
                        PushDeliveryClient.noop(), redis, keys, kafka, mapper);
                yield () -> consumer.onRecord(record);
            }
            case "telemetry" -> {
                ClickHouseTelemetrySinkConsumer consumer = new ClickHouseTelemetrySinkConsumer(
                        mock(TelemetryBatchSink.class), null, kafka, null, mapper, Clock.systemUTC(), 1);
                yield () -> consumer.onBatch(List.of(record.value()));
            }
            default -> throw new IllegalArgumentException(type);
        };
    }
}
