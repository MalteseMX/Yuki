package app.maltese.yuki.worker.telemetry;

import app.maltese.yuki.common.id.UuidV7;
import app.maltese.yuki.common.event.EventEnvelope;
import app.maltese.yuki.common.event.EventProducer;
import app.maltese.yuki.common.event.EventType;
import app.maltese.yuki.common.event.SchemaVersion;
import app.maltese.yuki.common.kafka.KafkaTopics;
import app.maltese.yuki.domain.telemetry.AuditLogRecord;
import app.maltese.yuki.domain.telemetry.LlmSpanRecord;
import app.maltese.yuki.domain.telemetry.TelemetryPublisher;
import app.maltese.yuki.domain.telemetry.ToolCallLogRecord;
import app.maltese.yuki.worker.observability.OtelTemporalContextPropagator;
import io.micrometer.tracing.Tracer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;

/**
 * Direct-to-Kafka publisher for high-frequency telemetry streams ({@code yuki.telemetry.raw}),
 * bypassing PostgreSQL outbox per {@code docs/event-contracts.md}.
 */
public final class KafkaTelemetryPublisher implements TelemetryPublisher {

    private static final Logger log = LoggerFactory.getLogger(KafkaTelemetryPublisher.class);

    private final KafkaTemplate<String, String> kafka;
    private final ObjectMapper mapper;
    private final Tracer tracer;

    public KafkaTelemetryPublisher(
            KafkaTemplate<String, String> kafka,
            ObjectMapper mapper,
            Tracer tracer) {
        this.kafka = kafka;
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
        this.tracer = tracer;
    }

    @Override
    public void publishLlmSpan(LlmSpanRecord record) {
        if (record == null) {
            return;
        }
        send(EventType.TELEMETRY_LLM_SPAN, record.spanId(), record.occurredAt(), record.userId(), record);
    }

    @Override
    public void publishToolCall(ToolCallLogRecord record) {
        if (record == null) {
            return;
        }
        send(EventType.TELEMETRY_TOOL_CALL, record.toolCallId(), record.occurredAt(), record.userId(), record);
    }

    @Override
    public void publishAudit(AuditLogRecord record) {
        if (record == null) {
            return;
        }
        send(EventType.TELEMETRY_AUDIT, record.eventId(), record.occurredAt(), record.userId(), record);
    }

    private void send(EventType type, UUID eventId, Instant occurredAt, UUID userId, Object payload) {
        if (kafka == null) {
            return;
        }
        try {
            String traceId = OtelTemporalContextPropagator.currentTraceId(tracer);
            EventEnvelope<Object> envelope = new EventEnvelope<>(
                    eventId == null ? UuidV7.next() : eventId,
                    type,
                    SchemaVersion.V1,
                    occurredAt == null ? Instant.now() : occurredAt,
                    EventProducer.WORKER,
                    userId,
                    traceId == null ? "" : traceId,
                    payload);
            String key = userId == null ? "system" : userId.toString();
            String json = mapper.writeValueAsString(envelope);
            ProducerRecord<String, String> record = new ProducerRecord<>(KafkaTopics.TELEMETRY_RAW, key, json);
            String traceparent = OtelTemporalContextPropagator.currentTraceparent(tracer);
            if (traceparent != null && !traceparent.isBlank()) {
                record.headers().add(
                        OtelTemporalContextPropagator.HEADER_TRACEPARENT,
                        traceparent.getBytes(StandardCharsets.UTF_8));
            }
            kafka.send(record);
        } catch (RuntimeException ex) {
            log.warn("Failed to emit telemetry event {} to {}: {}",
                    type.wireValue(), KafkaTopics.TELEMETRY_RAW, ex.getMessage());
        }
    }
}
