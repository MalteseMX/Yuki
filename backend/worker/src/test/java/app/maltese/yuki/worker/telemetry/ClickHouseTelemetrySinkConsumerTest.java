package app.maltese.yuki.worker.telemetry;

import app.maltese.yuki.audit.archive.PayloadSanitizer;
import app.maltese.yuki.audit.archive.RustFsArchiveWriter;
import app.maltese.yuki.common.event.EventEnvelope;
import app.maltese.yuki.common.event.EventProducer;
import app.maltese.yuki.common.event.EventType;
import app.maltese.yuki.common.event.SchemaVersion;
import app.maltese.yuki.common.kafka.KafkaTopics;
import app.maltese.yuki.domain.telemetry.AuditLogRecord;
import app.maltese.yuki.domain.telemetry.LlmSpanRecord;
import app.maltese.yuki.domain.telemetry.TelemetryBatchSink;
import app.maltese.yuki.domain.telemetry.ToolCallLogRecord;
import app.maltese.yuki.domain.workspace.ObjectStoragePort;
import app.maltese.yuki.worker.observability.YukiMetrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ClickHouseTelemetrySinkConsumerTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Clock FIXED_CLOCK =
            Clock.fixed(Instant.parse("2026-12-16T15:00:00Z"), ZoneOffset.UTC);

    @Test
    @SuppressWarnings("unchecked")
    void archivesRawPayloadAndFlushesAutomaticallyAtBatchThreshold() {
        TelemetryBatchSink batchSink = mock(TelemetryBatchSink.class);
        KafkaTemplate<String, String> dlqKafka = mock(KafkaTemplate.class);
        YukiMetrics metrics = new YukiMetrics(new SimpleMeterRegistry());

        Map<String, byte[]> bucketStore = new ConcurrentHashMap<>();
        RustFsArchiveWriter archiver = new RustFsArchiveWriter(
                inMemoryObjectStorage(bucketStore), "yuki-data", new PayloadSanitizer(MAPPER));

        ClickHouseTelemetrySinkConsumer sink = new ClickHouseTelemetrySinkConsumer(
                batchSink, archiver, dlqKafka, metrics, MAPPER, FIXED_CLOCK, 2, 2);

        UUID userId = UUID.randomUUID();
        UUID assistantId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();

        LlmSpanRecord span = new LlmSpanRecord(
                UUID.randomUUID(), FIXED_CLOCK.instant(), userId, assistantId, runId, runId, null,
                "main", 1, "chat", null, "gpt-5", "medium", 200, "success", null,
                95, 620, 800, 400, 120, 10, 2100, true,
                null, null, 0L, 0, "{\"prompt\":\"hello\",\"api_key\":\"sk-secret1234567890\"}");
        ToolCallLogRecord toolCall = new ToolCallLogRecord(
                UUID.randomUUID(), FIXED_CLOCK.instant(), userId, assistantId, runId, runId,
                "main", "web_search", false, "succeeded", "skipped", null, 180, null);

        sink.onMessage(MAPPER.writeValueAsString(new EventEnvelope<>(
                span.spanId(), EventType.TELEMETRY_LLM_SPAN, SchemaVersion.V1,
                span.occurredAt(), EventProducer.WORKER, userId, "trace-abc", span)));
        assertThat(sink.bufferedSize()).isEqualTo(1);

        sink.onMessage(MAPPER.writeValueAsString(new EventEnvelope<>(
                toolCall.toolCallId(), EventType.TELEMETRY_TOOL_CALL, SchemaVersion.V1,
                toolCall.occurredAt(), EventProducer.WORKER, userId, "trace-abc", toolCall)));
        assertThat(sink.bufferedSize()).isZero();

        ArgumentCaptor<List<LlmSpanRecord>> spanCaptor = ArgumentCaptor.forClass(List.class);
        verify(batchSink, times(1)).writeLlmSpans(spanCaptor.capture());
        verify(batchSink, times(1)).writeToolCalls(any());

        LlmSpanRecord flushedSpan = spanCaptor.getValue().get(0);
        assertThat(flushedSpan.rawPayloadJson()).isNull();
        assertThat(flushedSpan.archiveBucket()).isEqualTo("yuki-data");
        assertThat(flushedSpan.archiveKey()).startsWith("archives/llm/2026/12/16/");
        assertThat(flushedSpan.archiveLength()).isGreaterThan(0);
        assertThat(bucketStore).hasSize(1);
    }

    @Test
    @SuppressWarnings("unchecked")
    void routesPersistentSinkFailuresToDeadLetterQueueAndIncrementsErrorMetric() {
        TelemetryBatchSink batchSink = mock(TelemetryBatchSink.class);
        KafkaTemplate<String, String> dlqKafka = mock(KafkaTemplate.class);
        when(dlqKafka.send(anyString(), anyString(), anyString()))
                .thenReturn(CompletableFuture.completedFuture(null));
        SimpleMeterRegistry meters = new SimpleMeterRegistry();
        YukiMetrics metrics = new YukiMetrics(meters);

        doThrow(new IllegalStateException("clickhouse unavailable")).when(batchSink).writeAuditLogs(any());

        ClickHouseTelemetrySinkConsumer sink = new ClickHouseTelemetrySinkConsumer(
                batchSink, null, dlqKafka, metrics, MAPPER, FIXED_CLOCK, 2, 2);

        UUID userId = UUID.randomUUID();
        AuditLogRecord audit = new AuditLogRecord(
                UUID.randomUUID(), FIXED_CLOCK.instant(), userId, "admin", "adm-1",
                "risk_policy", "publish", "high", "success", "risk_policy", "3", "{}");
        sink.onMessage(MAPPER.writeValueAsString(new EventEnvelope<>(
                audit.eventId(), EventType.TELEMETRY_AUDIT, SchemaVersion.V1,
                audit.occurredAt(), EventProducer.WORKER, userId, "trace-abc", audit)));
        sink.flushNow();

        verify(batchSink, times(2)).writeAuditLogs(any());
        verify(dlqKafka, times(1)).send(eq(KafkaTopics.TELEMETRY_RAW_DLQ), eq("audit"), anyString());
        assertThat(meters.find("yuki.telemetry.sink.errors").tag("table", "audit").counter()).isNotNull();
    }

    @Test
    @SuppressWarnings("unchecked")
    void flushesBatchSynchronouslyBeforeReturningSoKafkaOffsetsMatchDurability() {
        TelemetryBatchSink batchSink = mock(TelemetryBatchSink.class);
        KafkaTemplate<String, String> dlqKafka = mock(KafkaTemplate.class);
        ClickHouseTelemetrySinkConsumer sink = new ClickHouseTelemetrySinkConsumer(
                batchSink, null, dlqKafka, new YukiMetrics(new SimpleMeterRegistry()), MAPPER, FIXED_CLOCK, 50, 2);

        UUID userId = UUID.randomUUID();
        AuditLogRecord audit = new AuditLogRecord(
                UUID.randomUUID(), FIXED_CLOCK.instant(), userId, "user", userId.toString(),
                "tool", "execute", "low", "success", "tool_call", "1", "{}");
        String envelope = MAPPER.writeValueAsString(new EventEnvelope<>(
                audit.eventId(), EventType.TELEMETRY_AUDIT, SchemaVersion.V1,
                audit.occurredAt(), EventProducer.WORKER, userId, "trace-xyz", audit));

        sink.onBatch(List.of(envelope));

        assertThat(sink.bufferedSize()).isZero();
        verify(batchSink, times(1)).writeAuditLogs(any());
    }

    private static ObjectStoragePort inMemoryObjectStorage(Map<String, byte[]> bucketStore) {
        return new ObjectStoragePort() {
            @Override
            public void putObject(String key, byte[] content, String contentType) {
                bucketStore.put(key, content.clone());
            }

            @Override
            public Optional<byte[]> getObject(String key) {
                return Optional.ofNullable(bucketStore.get(key));
            }

            @Override
            public void deleteObject(String key) {
                bucketStore.remove(key);
            }
        };
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 50})
    @SuppressWarnings("unchecked")
    void propagatesFailedDlqDeliveryAfterSinkFailureAtAnyBatchThreshold(int batchSize) {
        TelemetryBatchSink writer = mock(TelemetryBatchSink.class);
        KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
        doThrow(new IllegalStateException("clickhouse unavailable")).when(writer).writeAuditLogs(any());
        when(kafka.send(anyString(), anyString(), anyString())).thenReturn(
                CompletableFuture.failedFuture(new IllegalStateException("broker unavailable")));
        ClickHouseTelemetrySinkConsumer sink = new ClickHouseTelemetrySinkConsumer(
                writer, null, kafka, null, MAPPER, FIXED_CLOCK, batchSize, 1);
        UUID userId = UUID.randomUUID();
        AuditLogRecord audit = new AuditLogRecord(
                UUID.randomUUID(), FIXED_CLOCK.instant(), userId, "user", userId.toString(),
                "tool", "execute", "low", "success", "tool_call", "1", "{}");
        String envelope = MAPPER.writeValueAsString(new EventEnvelope<>(
                audit.eventId(), EventType.TELEMETRY_AUDIT, SchemaVersion.V1,
                audit.occurredAt(), EventProducer.WORKER, userId, "trace", audit));

        assertThatThrownBy(() -> sink.onBatch(List.of(envelope)))
                .hasRootCauseMessage("broker unavailable");
        verify(kafka).send(KafkaTopics.TELEMETRY_RAW_DLQ, "audit", envelope);
    }
}
