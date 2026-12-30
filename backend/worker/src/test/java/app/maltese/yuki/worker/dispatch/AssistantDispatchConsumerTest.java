package app.maltese.yuki.worker.dispatch;

import app.maltese.yuki.common.kafka.KafkaTopics;
import app.maltese.yuki.common.redis.RedisKeys;
import app.maltese.yuki.worker.schedule.ScheduleSyncPort;
import app.maltese.yuki.worker.temporal.ApprovalDecisionSignal;
import app.maltese.yuki.worker.temporal.AssistantMessageSignal;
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
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AssistantDispatchConsumerTest {

    @SuppressWarnings("unchecked")
    @Test
    void consumerDispatchesMessageCancelCompactApprovalWithIdempotencyAndDlqFallback() {
        AssistantWorkflowDispatcher dispatcher = mock(AssistantWorkflowDispatcher.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        KafkaTemplate<String, String> kafkaTemplate = mock(KafkaTemplate.class);
        when(kafkaTemplate.send(any(ProducerRecord.class))).thenReturn(CompletableFuture.completedFuture(null));

        RedisKeys keys = RedisKeys.of("test");
        ScheduleSyncPort scheduleSync = mock(ScheduleSyncPort.class);
        AssistantDispatchConsumer consumer = new AssistantDispatchConsumer(
                dispatcher, scheduleSync, redis, keys, kafkaTemplate, new ObjectMapper());

        UUID eventId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        UUID assistantId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        UUID msgId = UUID.randomUUID();

        when(valueOps.setIfAbsent(eq(keys.dispatchDedup(eventId)), eq("1"), any(Duration.class)))
                .thenReturn(true, false);

        String payload = """
                {"assistantId":"%s","runId":"%s","messageId":"%s","contentText":"Hello Yuki","triggerType":"user_message","coalesceMs":1500}
                """.formatted(assistantId, runId, msgId);
        ConsumerRecord<String, String> msgRec = new ConsumerRecord<>(
                KafkaTopics.ASSISTANT_DISPATCH, 0, 1L, assistantId.toString(), payload);
        msgRec.headers().add("id", eventId.toString().getBytes(StandardCharsets.UTF_8));
        msgRec.headers().add("eventType", "assistant.message.created".getBytes(StandardCharsets.UTF_8));
        msgRec.headers().add("x-yuki-user-id", userId.toString().getBytes(StandardCharsets.UTF_8));

        // First delivery -> dispatched
        consumer.onRecord(msgRec);
        // Duplicate delivery -> skipped by Redis dedup
        consumer.onRecord(msgRec);

        ArgumentCaptor<AssistantMessageSignal> sigCap = ArgumentCaptor.forClass(AssistantMessageSignal.class);
        verify(dispatcher, times(1)).signalWithStartMessage(eq(userId), eq(assistantId), sigCap.capture());
        assertThat(sigCap.getValue().runId).isEqualTo(runId.toString());
        assertThat(sigCap.getValue().text).isEqualTo("Hello Yuki");
        assertThat(sigCap.getValue().coalesceMs).isEqualTo(1500);

        // Cancel event
        UUID cancelEventId = UUID.randomUUID();
        when(valueOps.setIfAbsent(eq(keys.dispatchDedup(cancelEventId)), eq("1"), any(Duration.class)))
                .thenReturn(true);
        ConsumerRecord<String, String> cancelRec = new ConsumerRecord<>(
                KafkaTopics.ASSISTANT_DISPATCH, 0, 2L, assistantId.toString(),
                "{\"assistantId\":\"" + assistantId + "\",\"runId\":\"" + runId + "\"}");
        cancelRec.headers().add("id", cancelEventId.toString().getBytes(StandardCharsets.UTF_8));
        cancelRec.headers().add("eventType", "assistant.run.cancel".getBytes(StandardCharsets.UTF_8));
        cancelRec.headers().add("x-yuki-user-id", userId.toString().getBytes(StandardCharsets.UTF_8));
        consumer.onRecord(cancelRec);
        verify(dispatcher, times(1)).signalCancel(userId, assistantId, runId);

        // Approval decided event
        UUID approvalEventId = UUID.randomUUID();
        UUID approvalId = UUID.randomUUID();
        when(valueOps.setIfAbsent(eq(keys.dispatchDedup(approvalEventId)), eq("1"), any(Duration.class)))
                .thenReturn(true);
        ConsumerRecord<String, String> approvalRec = new ConsumerRecord<>(
                KafkaTopics.ASSISTANT_DISPATCH, 0, 3L, assistantId.toString(),
                "{\"assistantId\":\"" + assistantId + "\",\"approvalId\":\"" + approvalId + "\",\"decision\":\"approved\",\"comment\":\"Proceed\"}");
        approvalRec.headers().add("id", approvalEventId.toString().getBytes(StandardCharsets.UTF_8));
        approvalRec.headers().add("eventType", "assistant.approval.decided".getBytes(StandardCharsets.UTF_8));
        approvalRec.headers().add("x-yuki-user-id", userId.toString().getBytes(StandardCharsets.UTF_8));
        consumer.onRecord(approvalRec);
        ArgumentCaptor<ApprovalDecisionSignal> appCap = ArgumentCaptor.forClass(ApprovalDecisionSignal.class);
        verify(dispatcher, times(1)).signalApprovalDecision(eq(userId), eq(assistantId), appCap.capture());
        assertThat(appCap.getValue().approvalId).isEqualTo(approvalId.toString());
        assertThat(appCap.getValue().decision).isEqualTo("approved");

        // Compact event
        UUID compactEventId = UUID.randomUUID();
        when(valueOps.setIfAbsent(eq(keys.dispatchDedup(compactEventId)), eq("1"), any(Duration.class)))
                .thenReturn(true);
        ConsumerRecord<String, String> compactRec = new ConsumerRecord<>(
                KafkaTopics.ASSISTANT_DISPATCH, 0, 4L, assistantId.toString(),
                "{\"assistantId\":\"" + assistantId + "\"}");
        compactRec.headers().add("id", compactEventId.toString().getBytes(StandardCharsets.UTF_8));
        compactRec.headers().add("eventType", "assistant.compact.requested".getBytes(StandardCharsets.UTF_8));
        compactRec.headers().add("x-yuki-user-id", userId.toString().getBytes(StandardCharsets.UTF_8));
        consumer.onRecord(compactRec);
        verify(dispatcher, times(1)).signalCompact(userId, assistantId);

        // Schedule sync event -> delegated to Temporal ScheduleSyncPort
        UUID scheduleSyncEventId = UUID.randomUUID();
        UUID scheduleId = UUID.randomUUID();
        when(valueOps.setIfAbsent(eq(keys.dispatchDedup(scheduleSyncEventId)), eq("1"), any(Duration.class)))
                .thenReturn(true);
        ConsumerRecord<String, String> scheduleSyncRec = new ConsumerRecord<>(
                KafkaTopics.ASSISTANT_DISPATCH, 0, 5L, assistantId.toString(),
                "{\"assistantId\":\"" + assistantId + "\",\"scheduleId\":\"" + scheduleId + "\",\"action\":\"upsert\"}");
        scheduleSyncRec.headers().add("id", scheduleSyncEventId.toString().getBytes(StandardCharsets.UTF_8));
        scheduleSyncRec.headers().add("eventType", "assistant.schedule.sync".getBytes(StandardCharsets.UTF_8));
        scheduleSyncRec.headers().add("x-yuki-user-id", userId.toString().getBytes(StandardCharsets.UTF_8));
        consumer.onRecord(scheduleSyncRec);
        verify(scheduleSync, times(1)).syncSchedule(userId, assistantId, scheduleId, "upsert");

        // Malformed payload -> routed to DLQ
        ConsumerRecord<String, String> badRec = new ConsumerRecord<>(
                KafkaTopics.ASSISTANT_DISPATCH, 0, 6L, assistantId.toString(), "{not-json");
        consumer.onRecord(badRec);
        ArgumentCaptor<ProducerRecord<String, String>> dlqCap = ArgumentCaptor.forClass(ProducerRecord.class);
        verify(kafkaTemplate, times(1)).send(dlqCap.capture());
        assertThat(dlqCap.getValue().topic()).isEqualTo(KafkaTopics.ASSISTANT_DISPATCH_DLQ);
        assertThat(dlqCap.getValue().headers().lastHeader("x-yuki-dlq-error")).isNotNull();
    }
}
