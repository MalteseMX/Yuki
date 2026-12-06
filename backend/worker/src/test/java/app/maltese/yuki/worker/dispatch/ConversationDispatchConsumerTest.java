package app.maltese.yuki.worker.dispatch;

import app.maltese.yuki.common.kafka.KafkaTopics;
import app.maltese.yuki.common.redis.RedisKeys;
import app.maltese.yuki.worker.temporal.ConversationMessageSignal;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ConversationDispatchConsumerTest {

    @SuppressWarnings("unchecked")
    @Test
    void consumerDispatchesMessageCancelCompactWithIdempotencyAndDlqFallback() {
        ConversationWorkflowDispatcher dispatcher = mock(ConversationWorkflowDispatcher.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        KafkaTemplate<String, String> kafkaTemplate = mock(KafkaTemplate.class);

        RedisKeys keys = RedisKeys.of("test");
        ConversationDispatchConsumer consumer = new ConversationDispatchConsumer(
                dispatcher, redis, keys, kafkaTemplate, new ObjectMapper());

        UUID eventId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        UUID convId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        UUID msgId = UUID.randomUUID();

        when(valueOps.setIfAbsent(eq(keys.dispatchDedup(eventId)), eq("1"), any(Duration.class)))
                .thenReturn(true, false);

        String payload = """
                {"conversation_id":"%s","run_id":"%s","message_id":"%s","content_text":"Hello Yuki","trigger_type":"user_message"}
                """.formatted(convId, runId, msgId);
        ConsumerRecord<String, String> msgRec = new ConsumerRecord<>(
                KafkaTopics.CONVERSATION_DISPATCH, 0, 1L, convId.toString(), payload);
        msgRec.headers().add("id", eventId.toString().getBytes(StandardCharsets.UTF_8));
        msgRec.headers().add("eventType", "conversation.message.created".getBytes(StandardCharsets.UTF_8));
        msgRec.headers().add("x-yuki-user-id", userId.toString().getBytes(StandardCharsets.UTF_8));

        // First delivery -> dispatched
        consumer.onRecord(msgRec);
        // Duplicate delivery -> skipped by Redis dedup
        consumer.onRecord(msgRec);

        ArgumentCaptor<ConversationMessageSignal> sigCap = ArgumentCaptor.forClass(ConversationMessageSignal.class);
        verify(dispatcher, times(1)).signalWithStartMessage(eq(userId), eq(convId), sigCap.capture());
        assertThat(sigCap.getValue().runId).isEqualTo(runId.toString());
        assertThat(sigCap.getValue().text).isEqualTo("Hello Yuki");

        // Cancel event
        UUID cancelEventId = UUID.randomUUID();
        when(valueOps.setIfAbsent(eq(keys.dispatchDedup(cancelEventId)), eq("1"), any(Duration.class)))
                .thenReturn(true);
        ConsumerRecord<String, String> cancelRec = new ConsumerRecord<>(
                KafkaTopics.CONVERSATION_DISPATCH, 0, 2L, convId.toString(),
                "{\"conversation_id\":\"" + convId + "\",\"run_id\":\"" + runId + "\"}");
        cancelRec.headers().add("id", cancelEventId.toString().getBytes(StandardCharsets.UTF_8));
        cancelRec.headers().add("eventType", "conversation.run.cancel".getBytes(StandardCharsets.UTF_8));
        cancelRec.headers().add("x-yuki-user-id", userId.toString().getBytes(StandardCharsets.UTF_8));
        consumer.onRecord(cancelRec);
        verify(dispatcher, times(1)).signalCancel(userId, convId, runId);

        // Compact event
        UUID compactEventId = UUID.randomUUID();
        when(valueOps.setIfAbsent(eq(keys.dispatchDedup(compactEventId)), eq("1"), any(Duration.class)))
                .thenReturn(true);
        ConsumerRecord<String, String> compactRec = new ConsumerRecord<>(
                KafkaTopics.CONVERSATION_DISPATCH, 0, 3L, convId.toString(),
                "{\"conversation_id\":\"" + convId + "\"}");
        compactRec.headers().add("id", compactEventId.toString().getBytes(StandardCharsets.UTF_8));
        compactRec.headers().add("eventType", "conversation.compact.requested".getBytes(StandardCharsets.UTF_8));
        compactRec.headers().add("x-yuki-user-id", userId.toString().getBytes(StandardCharsets.UTF_8));
        consumer.onRecord(compactRec);
        verify(dispatcher, times(1)).signalCompact(userId, convId);

        // Malformed payload -> routed to DLQ
        ConsumerRecord<String, String> badRec = new ConsumerRecord<>(
                KafkaTopics.CONVERSATION_DISPATCH, 0, 4L, convId.toString(), "{not-json");
        consumer.onRecord(badRec);
        ArgumentCaptor<ProducerRecord<String, String>> dlqCap = ArgumentCaptor.forClass(ProducerRecord.class);
        verify(kafkaTemplate, times(1)).send(dlqCap.capture());
        assertThat(dlqCap.getValue().topic()).isEqualTo(KafkaTopics.CONVERSATION_DISPATCH_DLQ);
        assertThat(dlqCap.getValue().headers().lastHeader("x-yuki-dlq-error")).isNotNull();
    }
}
