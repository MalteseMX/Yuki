package app.maltese.yuki.worker.telemetry;

import app.maltese.yuki.audit.archive.PayloadSanitizer;
import app.maltese.yuki.audit.archive.RustFsArchiveWriter;
import app.maltese.yuki.audit.clickhouse.TelemetryBatchSink;
import app.maltese.yuki.common.event.EventEnvelope;
import app.maltese.yuki.common.event.EventProducer;
import app.maltese.yuki.common.event.EventType;
import app.maltese.yuki.common.event.SchemaVersion;
import app.maltese.yuki.common.kafka.KafkaTopics;
import app.maltese.yuki.domain.telemetry.AuditLogRecord;
import app.maltese.yuki.domain.telemetry.LlmSpanRecord;
import app.maltese.yuki.domain.telemetry.ToolCallLogRecord;
import app.maltese.yuki.domain.workspace.ObjectStoragePort;
import app.maltese.yuki.worker.observability.OtelTemporalContextPropagator;
import app.maltese.yuki.worker.observability.YukiMetrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.temporal.activity.ActivityInterface;
import io.temporal.activity.ActivityMethod;
import io.temporal.activity.ActivityOptions;
import io.temporal.client.WorkflowClientOptions;
import io.temporal.client.WorkflowOptions;
import io.temporal.testing.TestEnvironmentOptions;
import io.temporal.testing.TestWorkflowEnvironment;
import io.temporal.worker.Worker;
import io.temporal.workflow.Workflow;
import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

class Phase7TelemetrySinkAndTracingTest {

    @WorkflowInterface
    public interface TraceProbeWorkflow {
        @WorkflowMethod
        String probe();
    }

    @ActivityInterface
    public interface TraceProbeActivity {
        @ActivityMethod
        String readTraceparent();
    }

    public static final class TraceProbeWorkflowImpl implements TraceProbeWorkflow {
        private final TraceProbeActivity activity = Workflow.newActivityStub(
                TraceProbeActivity.class,
                ActivityOptions.newBuilder().setStartToCloseTimeout(Duration.ofSeconds(5)).build());

        @Override
        public String probe() {
            return activity.readTraceparent();
        }
    }

    public static final class TraceProbeActivityImpl implements TraceProbeActivity {
        @Override
        public String readTraceparent() {
            return OtelTemporalContextPropagator.currentTraceparent(null);
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void sinkArchivesPayloadsFlushesAtBatchThresholdAndRoutesPersistentFailuresToDlq() {
        ObjectMapper mapper = new ObjectMapper();
        TelemetryBatchSink chWriter = mock(TelemetryBatchSink.class);
        KafkaTemplate<String, String> dlqKafka = mock(KafkaTemplate.class);
        SimpleMeterRegistry meters = new SimpleMeterRegistry();
        YukiMetrics metrics = new YukiMetrics(meters);

        Map<String, byte[]> bucketStore = new ConcurrentHashMap<>();
        ObjectStoragePort storage = new ObjectStoragePort() {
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
        RustFsArchiveWriter archiver = new RustFsArchiveWriter(storage, "yuki-data", new PayloadSanitizer(mapper));
        Clock fixedClock = Clock.fixed(Instant.parse("2026-12-16T15:00:00Z"), ZoneOffset.UTC);

        // Threshold = 2 triggers automatic micro-batch flush on the 2nd record
        ClickHouseTelemetrySinkConsumer sink = new ClickHouseTelemetrySinkConsumer(
                chWriter, archiver, dlqKafka, metrics, mapper, fixedClock, 2, 2);

        UUID uid = UUID.randomUUID();
        UUID aid = UUID.randomUUID();
        UUID rid = UUID.randomUUID();

        LlmSpanRecord span = new LlmSpanRecord(
                UUID.randomUUID(), fixedClock.instant(), uid, aid, rid, rid, null,
                "main", 1, "chat", null, "gpt-5", "medium", 200, "success", null,
                95, 620, 800, 400, 120, 10, 2100, true,
                null, null, 0L, 0, "{\"prompt\":\"hello\",\"api_key\":\"sk-secret1234567890\"}");
        ToolCallLogRecord tool = new ToolCallLogRecord(
                UUID.randomUUID(), fixedClock.instant(), uid, aid, rid, rid,
                "main", "web_search", false, "succeeded", "skipped", null, 180, null);

        sink.onMessage(mapper.writeValueAsString(new EventEnvelope<>(
                span.spanId(), EventType.TELEMETRY_LLM_SPAN, SchemaVersion.V1,
                span.occurredAt(), EventProducer.WORKER, uid, "trace-abc", span)));
        assertThat(sink.bufferedSize()).isEqualTo(1);

        sink.onMessage(mapper.writeValueAsString(new EventEnvelope<>(
                tool.toolCallId(), EventType.TELEMETRY_TOOL_CALL, SchemaVersion.V1,
                tool.occurredAt(), EventProducer.WORKER, uid, "trace-abc", tool)));
        assertThat(sink.bufferedSize()).isZero();

        ArgumentCaptor<List<LlmSpanRecord>> spanCaptor = ArgumentCaptor.forClass(List.class);
        verify(chWriter, times(1)).writeLlmSpans(spanCaptor.capture());
        verify(chWriter, times(1)).writeToolCalls(any());

        LlmSpanRecord flushedSpan = spanCaptor.getValue().get(0);
        assertThat(flushedSpan.rawPayloadJson()).isNull();
        assertThat(flushedSpan.archiveBucket()).isEqualTo("yuki-data");
        assertThat(flushedSpan.archiveKey()).startsWith("archives/llm/2026/12/16/");
        assertThat(flushedSpan.archiveLength()).isGreaterThan(0);
        assertThat(bucketStore).hasSize(1);

        // Verify DLQ routing on persistent ClickHouse failure
        doThrow(new IllegalStateException("ch unavailable")).when(chWriter).writeAuditLogs(any());
        AuditLogRecord audit = new AuditLogRecord(
                UUID.randomUUID(), fixedClock.instant(), uid, "admin", "adm-1",
                "risk_policy", "publish", "high", "success", "risk_policy", "3", "{}");
        sink.onMessage(mapper.writeValueAsString(new EventEnvelope<>(
                audit.eventId(), EventType.TELEMETRY_AUDIT, SchemaVersion.V1,
                audit.occurredAt(), EventProducer.WORKER, uid, "trace-abc", audit)));
        sink.flushNow();

        verify(chWriter, times(2)).writeAuditLogs(any());
        verify(dlqKafka, times(1)).send(eq(KafkaTopics.TELEMETRY_RAW_DLQ), eq("audit"), anyString());
        assertThat(meters.find("yuki.telemetry.sink.errors").tag("table", "audit").counter()).isNotNull();
    }

    @Test
    @SuppressWarnings("unchecked")
    void kafkaPublisherAttachesTraceparentAndMetricsRecordLlmAndTools() {
        KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
        ObjectMapper mapper = new ObjectMapper();
        KafkaTelemetryPublisher publisher = new KafkaTelemetryPublisher(kafka, mapper, null);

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

            ArgumentCaptor<ProducerRecord<String, String>> cap = ArgumentCaptor.forClass(ProducerRecord.class);
            verify(kafka).send(cap.capture());
            ProducerRecord<String, String> rec = cap.getValue();
            assertThat(rec.topic()).isEqualTo(KafkaTopics.TELEMETRY_RAW);
            assertThat(new String(rec.headers().lastHeader("traceparent").value(), StandardCharsets.UTF_8))
                    .isEqualTo(traceparent);

            SimpleMeterRegistry meters = new SimpleMeterRegistry();
            YukiMetrics metrics = new YukiMetrics(meters);
            metrics.recordLlmSpan(span);
            metrics.recordToolCall(new ToolCallLogRecord(
                    UUID.randomUUID(), Instant.now(), span.userId(), span.assistantId(),
                    span.rootRunId(), span.runId(), "main", "memory_graph_search", false,
                    "succeeded", "skipped", null, 45, null));

            assertThat(meters.find("yuki.llm.requests").tag("model", "gpt-5").counter().count()).isEqualTo(1.0);
            assertThat(meters.find("yuki.llm.tokens").tag("type", "cached").counter().count()).isEqualTo(600.0);
            assertThat(meters.find("yuki.llm.cost.micros").counter().count()).isEqualTo(4200.0);
            assertThat(meters.find("yuki.tool.calls").tag("tool", "memory_graph_search").counter().count()).isEqualTo(1.0);
        } finally {
            OtelTemporalContextPropagator.clearThreadTrace();
        }
    }

    @Test
    void temporalContextPropagatorCarriesW3cTraceparentAcrossWorkflowAndActivity() {
        OtelTemporalContextPropagator propagator = new OtelTemporalContextPropagator(null);
        TestWorkflowEnvironment env = TestWorkflowEnvironment.newInstance(
                TestEnvironmentOptions.newBuilder()
                        .setWorkflowClientOptions(WorkflowClientOptions.newBuilder()
                                .setContextPropagators(List.of(propagator))
                                .build())
                        .build());
        try {
            Worker worker = env.newWorker("trace-probe-q");
            worker.registerWorkflowImplementationTypes(TraceProbeWorkflowImpl.class);
            worker.registerActivitiesImplementations(new TraceProbeActivityImpl());
            env.start();

            String traceId = "0af7651916cd43dd8448eb211c80319c";
            String traceparent = "00-" + traceId + "-b7ad6b7169203331-01";
            OtelTemporalContextPropagator.setThreadTrace(traceId, traceparent);
            try {
                TraceProbeWorkflow wf = env.getWorkflowClient().newWorkflowStub(
                        TraceProbeWorkflow.class,
                        WorkflowOptions.newBuilder().setTaskQueue("trace-probe-q").build());
                String observedInActivity = wf.probe();
                assertThat(observedInActivity).isEqualTo(traceparent);
            } finally {
                OtelTemporalContextPropagator.clearThreadTrace();
            }
        } finally {
            env.close();
        }
    }
}
