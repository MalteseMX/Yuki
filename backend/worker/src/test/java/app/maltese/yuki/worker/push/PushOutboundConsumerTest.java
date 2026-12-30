package app.maltese.yuki.worker.push;

import app.maltese.yuki.common.kafka.KafkaTopics;
import app.maltese.yuki.common.redis.RedisKeys;
import app.maltese.yuki.domain.account.DevicePlatform;
import app.maltese.yuki.domain.account.UserDevice;
import app.maltese.yuki.domain.account.UserDeviceRepository;
import app.maltese.yuki.domain.assistant.Assistant;
import app.maltese.yuki.domain.assistant.AssistantRepository;
import app.maltese.yuki.domain.shared.RawJson;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PushOutboundConsumerTest {

    @SuppressWarnings("unchecked")
    @Test
    void deliversPushNotificationOnceAndDeduplicatesDuplicateEventIds() {
        UUID userId = UUID.randomUUID();
        UUID assistantId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        Instant now = Instant.now();

        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        RedisKeys keys = RedisKeys.of("test");
        KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);

        UserDeviceRepository devices = mock(UserDeviceRepository.class);
        AssistantRepository assistants = mock(AssistantRepository.class);
        PushDeliveryClient pushClient = mock(PushDeliveryClient.class);
        when(devices.listByUser(userId)).thenReturn(List.of(
                new UserDevice(UUID.randomUUID(), userId, "ios-1", DevicePlatform.IOS,
                        "ExponentPushToken[abc]", now, now)));
        when(assistants.findById(userId, assistantId)).thenReturn(Optional.of(new Assistant(
                assistantId, userId, "Yuki", null, "", "", "gpt-5.2",
                RawJson.EMPTY_OBJECT, RawJson.EMPTY_OBJECT, 0, 0, 0, 1, 0, false, false, now, now, now)));
        when(valueOps.setIfAbsent(eq(keys.pushDedup(eventId)), eq("1"), any(Duration.class)))
                .thenReturn(true, false);

        PushOutboundConsumer consumer = new PushOutboundConsumer(
                devices, assistants, pushClient, redis, keys, kafka, new ObjectMapper());
        ConsumerRecord<String, String> record = new ConsumerRecord<>(
                KafkaTopics.PUSH_OUTBOUND, 0, 1L, userId.toString(),
                "{\"userId\":\"" + userId + "\",\"assistantId\":\"" + assistantId
                        + "\",\"messageId\":\"" + UUID.randomUUID() + "\",\"preview\":\"Hello!\"}");
        record.headers().add("id", eventId.toString().getBytes(StandardCharsets.UTF_8));

        consumer.onRecord(record);
        consumer.onRecord(record);

        verify(pushClient, times(1)).sendBatch(
                eq(List.of("ExponentPushToken[abc]")), eq("Yuki"), eq("Hello!"), any(Map.class));
    }

    @SuppressWarnings("unchecked")
    @Test
    void releasesDedupKeyWhenDeliveryFailsSoDlqReplaySucceeds() {
        UUID userId = UUID.randomUUID();
        UUID assistantId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        Instant now = Instant.now();

        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        RedisKeys keys = RedisKeys.of("test");
        KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
        when(kafka.send(any(org.apache.kafka.clients.producer.ProducerRecord.class)))
                .thenReturn(CompletableFuture.completedFuture(null));

        UserDeviceRepository devices = mock(UserDeviceRepository.class);
        AssistantRepository assistants = mock(AssistantRepository.class);
        PushDeliveryClient pushClient = mock(PushDeliveryClient.class);
        when(devices.listByUser(userId)).thenThrow(new IllegalStateException("db down"));
        when(valueOps.setIfAbsent(eq(keys.pushDedup(eventId)), eq("1"), any(Duration.class)))
                .thenReturn(true);

        PushOutboundConsumer consumer = new PushOutboundConsumer(
                devices, assistants, pushClient, redis, keys, kafka, new ObjectMapper());
        ConsumerRecord<String, String> record = new ConsumerRecord<>(
                KafkaTopics.PUSH_OUTBOUND, 0, 1L, userId.toString(),
                "{\"userId\":\"" + userId + "\",\"assistantId\":\"" + assistantId + "\",\"preview\":\"Hi\"}");
        record.headers().add("id", eventId.toString().getBytes(StandardCharsets.UTF_8));

        consumer.onRecord(record);

        verify(redis).delete(keys.pushDedup(eventId));
        verify(kafka).send(any(org.apache.kafka.clients.producer.ProducerRecord.class));
    }
}
