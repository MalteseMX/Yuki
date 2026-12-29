package app.maltese.yuki.worker.telemetry;

import app.maltese.yuki.common.kafka.KafkaTopics;
import app.maltese.yuki.domain.telemetry.LlmSpanRecord;
import app.maltese.yuki.worker.observability.OtelTemporalContextPropagator;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class KafkaTelemetryPublisherTest {

    @Test
    @SuppressWarnings("unchecked")
    void attachesW3cTraceparentHeaderWhenPublishingLlmSpan() {
        KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
        KafkaTelemetryPublisher publisher = new KafkaTelemetryPublisher(kafka, new ObjectMapper(), null);

        String traceId = "4bf92f3577b34da6a3ce929d0e0e4736";
        String traceparent = "00-" + traceId + "-00f067aa0ba902b7-01";
        OtelTemporalContextPropagator.setThreadTrace(traceId, traceparent);
        try {
            LlmSpanRecord span = new LlmSpanRecord(
                    UUID.randomUUID(), Instant.now(), UUID.randomUUID(), UUID.randomUUID(),
                    UUID.randomUUID(), UUID.randomUUID(), null, "main", 1, "chat", null,
                    "gpt-5", "medium", 200, "success", null, 110, 750, 1000, 600, 200, 30, 4200,
                    true, null, null, 0L, 0, null);
            publisher.publishLlmSpan(span);

            ArgumentCaptor<ProducerRecord<String, String>> recordCaptor =
                    ArgumentCaptor.forClass(ProducerRecord.class);
            verify(kafka).send(recordCaptor.capture());

            ProducerRecord<String, String> record = recordCaptor.getValue();
            assertThat(record.topic()).isEqualTo(KafkaTopics.TELEMETRY_RAW);
            assertThat(new String(record.headers().lastHeader("traceparent").value(), StandardCharsets.UTF_8))
                    .isEqualTo(traceparent);
        } finally {
            OtelTemporalContextPropagator.clearThreadTrace();
        }
    }
}
