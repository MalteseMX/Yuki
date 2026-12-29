package app.maltese.yuki.worker.telemetry;

import app.maltese.yuki.audit.archive.ArchivePointer;
import app.maltese.yuki.audit.archive.RustFsArchiveWriter;
import app.maltese.yuki.domain.telemetry.TelemetryBatchSink;
import app.maltese.yuki.common.event.EventType;
import app.maltese.yuki.common.kafka.KafkaConsumerGroups;
import app.maltese.yuki.common.kafka.KafkaTopics;
import app.maltese.yuki.domain.telemetry.AuditLogRecord;
import app.maltese.yuki.domain.telemetry.LlmSpanRecord;
import app.maltese.yuki.domain.telemetry.ToolCallLogRecord;
import app.maltese.yuki.worker.observability.YukiMetrics;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Micro-batching Kafka consumer for {@code yuki.telemetry.raw}.
 *
 * <p>Buffers incoming telemetry records and flushes whenever either {@code maxBatchSize} (default 200)
 * is reached or the periodic flush timer (default 1s) fires. Sanitizes and archives raw LLM
 * request/response payloads into RustFS before bulk-inserting into ClickHouse; permanently failing
 * records are routed to {@code yuki.telemetry.raw.dlq}.
 */
public final class ClickHouseTelemetrySinkConsumer {

    private static final Logger log = LoggerFactory.getLogger(ClickHouseTelemetrySinkConsumer.class);

    private record BufferedItem<T>(T value, String rawEnvelope) {
    }

    private final TelemetryBatchSink writer;
    private final RustFsArchiveWriter archiveWriter;
    private final KafkaTemplate<String, String> dlqKafka;
    private final YukiMetrics metrics;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final int maxBatchSize;
    private final int maxRetries;

    private final ConcurrentLinkedQueue<BufferedItem<LlmSpanRecord>> llmQueue = new ConcurrentLinkedQueue<>();
    private final ConcurrentLinkedQueue<BufferedItem<ToolCallLogRecord>> toolQueue = new ConcurrentLinkedQueue<>();
    private final ConcurrentLinkedQueue<BufferedItem<AuditLogRecord>> auditQueue = new ConcurrentLinkedQueue<>();
    private final AtomicInteger bufferedCount = new AtomicInteger(0);
    private final Object flushLock = new Object();

    public ClickHouseTelemetrySinkConsumer(
            TelemetryBatchSink writer,
            RustFsArchiveWriter archiveWriter,
            KafkaTemplate<String, String> dlqKafka,
            YukiMetrics metrics,
            ObjectMapper mapper,
            Clock clock,
            int maxBatchSize) {
        this(writer, archiveWriter, dlqKafka, metrics, mapper, clock, maxBatchSize, 3);
    }

    public ClickHouseTelemetrySinkConsumer(
            TelemetryBatchSink writer,
            RustFsArchiveWriter archiveWriter,
            KafkaTemplate<String, String> dlqKafka,
            YukiMetrics metrics,
            ObjectMapper mapper,
            Clock clock,
            int maxBatchSize,
            int maxRetries) {
        this.writer = writer;
        this.archiveWriter = archiveWriter;
        this.dlqKafka = dlqKafka;
        this.metrics = metrics;
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
        this.clock = clock == null ? Clock.systemUTC() : clock;
        this.maxBatchSize = Math.max(1, maxBatchSize);
        this.maxRetries = Math.max(1, maxRetries);
    }

    @KafkaListener(
            topics = KafkaTopics.TELEMETRY_RAW,
            groupId = KafkaConsumerGroups.CLICKHOUSE_SINK,
            batch = "true")
    public void onBatch(List<String> rawMessages) {
        if (rawMessages == null || rawMessages.isEmpty()) {
            return;
        }
        for (String rawMessage : rawMessages) {
            onMessage(rawMessage);
        }
        // Flush synchronously before returning so Kafka only commits offsets after records are
        // persisted to ClickHouse (or routed to DLQ), preventing data loss on worker crash.
        flushNow();
    }

    public void onMessage(String rawMessage) {
        if (rawMessage == null || rawMessage.isBlank()) {
            return;
        }
        try {
            JsonNode root = mapper.readTree(rawMessage);
            JsonNode typeNode = root.has("eventType") ? root.get("eventType") : root.get("event_type");
            JsonNode payloadNode = root.get("payload");
            if (typeNode == null || payloadNode == null || payloadNode.isNull()) {
                routeDlq("malformed", rawMessage);
                return;
            }
            EventType type = parseEventType(typeNode.asString());
            switch (type) {
                case TELEMETRY_LLM_SPAN -> {
                    LlmSpanRecord rec = mapper.treeToValue(payloadNode, LlmSpanRecord.class);
                    llmQueue.add(new BufferedItem<>(rec, rawMessage));
                }
                case TELEMETRY_TOOL_CALL -> {
                    ToolCallLogRecord rec = mapper.treeToValue(payloadNode, ToolCallLogRecord.class);
                    toolQueue.add(new BufferedItem<>(rec, rawMessage));
                }
                case TELEMETRY_AUDIT -> {
                    AuditLogRecord rec = mapper.treeToValue(payloadNode, AuditLogRecord.class);
                    auditQueue.add(new BufferedItem<>(rec, rawMessage));
                }
                default -> {
                    log.debug("Ignoring non-telemetry event type {} on {}", type, KafkaTopics.TELEMETRY_RAW);
                    return;
                }
            }
            if (bufferedCount.incrementAndGet() >= maxBatchSize) {
                flushNow();
            }
        } catch (Exception ex) {
            log.warn("Failed to parse telemetry message, routing to DLQ: {}", ex.getMessage());
            routeDlq("parse_error", rawMessage);
        }
    }

    @Scheduled(fixedDelayString = "${yuki.telemetry.sink.flush-interval-ms:1000}")
    public void scheduledFlush() {
        if (bufferedCount.get() > 0) {
            flushNow();
        }
    }

    @PreDestroy
    public void shutdown() {
        flushNow();
    }

    public void flushNow() {
        synchronized (flushLock) {
            flushLlmSpans();
            flushToolCalls();
            flushAuditLogs();
        }
    }

    public int bufferedSize() {
        return bufferedCount.get();
    }

    private void flushLlmSpans() {
        List<BufferedItem<LlmSpanRecord>> batch = drain(llmQueue);
        if (batch.isEmpty()) {
            return;
        }
        List<LlmSpanRecord> spans = batch.stream().map(BufferedItem::value).toList();
        List<LlmSpanRecord> enriched = archivePayloads(spans);
        writeWithRetry("llm_span", () -> writer.writeLlmSpans(enriched), batch);
    }

    private void flushToolCalls() {
        List<BufferedItem<ToolCallLogRecord>> batch = drain(toolQueue);
        if (batch.isEmpty()) {
            return;
        }
        List<ToolCallLogRecord> rows = batch.stream().map(BufferedItem::value).toList();
        writeWithRetry("tool_call", () -> writer.writeToolCalls(rows), batch);
    }

    private void flushAuditLogs() {
        List<BufferedItem<AuditLogRecord>> batch = drain(auditQueue);
        if (batch.isEmpty()) {
            return;
        }
        List<AuditLogRecord> rows = batch.stream().map(BufferedItem::value).toList();
        writeWithRetry("audit", () -> writer.writeAuditLogs(rows), batch);
    }

    private List<LlmSpanRecord> archivePayloads(List<LlmSpanRecord> spans) {
        if (archiveWriter == null) {
            return spans.stream().map(LlmSpanRecord::withoutRawPayload).toList();
        }
        try {
            Map<UUID, ArchivePointer> pointers = archiveWriter.archiveBatch(spans, clock.instant());
            if (pointers.isEmpty()) {
                return spans.stream().map(LlmSpanRecord::withoutRawPayload).toList();
            }
            List<LlmSpanRecord> result = new ArrayList<>(spans.size());
            for (LlmSpanRecord s : spans) {
                ArchivePointer ptr = pointers.get(s.spanId());
                if (ptr != null) {
                    result.add(s.withArchive(ptr.bucket(), ptr.key(), ptr.offset(), ptr.length()));
                } else {
                    result.add(s.withoutRawPayload());
                }
            }
            return result;
        } catch (RuntimeException ex) {
            log.warn("RustFS LLM archive batch failed; proceeding with ClickHouse insert without archive pointers: {}",
                    ex.getMessage());
            if (metrics != null) {
                metrics.recordSinkError("rustfs_archive");
            }
            return spans.stream().map(LlmSpanRecord::withoutRawPayload).toList();
        }
    }

    private <T> void writeWithRetry(String table, Runnable writeOp, List<BufferedItem<T>> batch) {
        if (writer == null) {
            return;
        }
        RuntimeException last = null;
        for (int attempt = 1; attempt <= maxRetries; attempt++) {
            try {
                writeOp.run();
                if (metrics != null) {
                    metrics.recordSinkFlushed(table, batch.size());
                }
                return;
            } catch (RuntimeException ex) {
                last = ex;
                log.warn("ClickHouse flush for {} (size={}, attempt={}/{}) failed: {}",
                        table, batch.size(), attempt, maxRetries, ex.getMessage());
            }
        }
        if (metrics != null) {
            metrics.recordSinkError(table);
        }
        log.error("Routing {} failed {} records to {}", batch.size(), table, KafkaTopics.TELEMETRY_RAW_DLQ, last);
        for (BufferedItem<T> item : batch) {
            routeDlq(table, item.rawEnvelope());
        }
    }

    private void routeDlq(String key, String rawMessage) {
        if (dlqKafka == null) {
            return;
        }
        try {
            dlqKafka.send(KafkaTopics.TELEMETRY_RAW_DLQ, key, rawMessage);
        } catch (RuntimeException ex) {
            log.error("Failed to route telemetry message to DLQ: {}", ex.getMessage());
        }
    }

    private <T> List<BufferedItem<T>> drain(ConcurrentLinkedQueue<BufferedItem<T>> queue) {
        List<BufferedItem<T>> batch = new ArrayList<>(Math.min(maxBatchSize, 64));
        while (batch.size() < maxBatchSize) {
            BufferedItem<T> item = queue.poll();
            if (item == null) {
                break;
            }
            bufferedCount.decrementAndGet();
            batch.add(item);
        }
        return batch;
    }

    private static EventType parseEventType(String raw) {
        try {
            return EventType.fromWireValue(raw);
        } catch (IllegalArgumentException ignored) {
            return EventType.valueOf(raw);
        }
    }
}
