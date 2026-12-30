package app.maltese.yuki.worker.dispatch;

import app.maltese.yuki.common.event.EventType;
import app.maltese.yuki.common.kafka.KafkaConsumerGroups;
import app.maltese.yuki.common.kafka.KafkaTopics;
import app.maltese.yuki.common.logging.LogContext;
import app.maltese.yuki.common.logging.LogFields;
import app.maltese.yuki.common.redis.RedisKeys;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.worker.observability.OtelTemporalContextPropagator;
import app.maltese.yuki.worker.schedule.ScheduleSyncPort;
import app.maltese.yuki.worker.temporal.ApprovalDecisionSignal;
import app.maltese.yuki.worker.temporal.AssistantMessageSignal;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.Header;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Consumes Debezium CDC Outbox events from {@code yuki.assistant.dispatch},
 * enforces Redis {@code event_id} idempotency, dispatches into Temporal {@code AssistantLoopWorkflow},
 * and routes unrecoverable records to {@code yuki.assistant.dispatch.dlq}.
 */
@Component
public class AssistantDispatchConsumer {

    private static final Logger log = LoggerFactory.getLogger(AssistantDispatchConsumer.class);
    private static final Duration DEDUP_TTL = Duration.ofHours(24);

    private final AssistantWorkflowDispatcher dispatcher;
    private final ScheduleSyncPort scheduleSyncPort;
    private final StringRedisTemplate redis;
    private final RedisKeys redisKeys;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper mapper;

    @Autowired
    public AssistantDispatchConsumer(
            AssistantWorkflowDispatcher dispatcher,
            ObjectProvider<ScheduleSyncPort> scheduleSyncPortProvider,
            StringRedisTemplate redis,
            RedisKeys redisKeys,
            KafkaTemplate<String, String> kafkaTemplate,
            ObjectMapper mapper) {
        this(dispatcher, scheduleSyncPortProvider.getIfAvailable(), redis, redisKeys, kafkaTemplate, mapper);
    }

    public AssistantDispatchConsumer(
            AssistantWorkflowDispatcher dispatcher,
            ScheduleSyncPort scheduleSyncPort,
            StringRedisTemplate redis,
            RedisKeys redisKeys,
            KafkaTemplate<String, String> kafkaTemplate,
            ObjectMapper mapper) {
        this.dispatcher = DomainPreconditions.requireNonNull(dispatcher, "dispatcher");
        this.scheduleSyncPort = scheduleSyncPort == null ? ScheduleSyncPort.noop() : scheduleSyncPort;
        this.redis = DomainPreconditions.requireNonNull(redis, "redis");
        this.redisKeys = DomainPreconditions.requireNonNull(redisKeys, "redisKeys");
        this.kafkaTemplate = kafkaTemplate;
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
    }

    @KafkaListener(
            topics = KafkaTopics.ASSISTANT_DISPATCH,
            groupId = KafkaConsumerGroups.ASSISTANT_DISPATCHER,
            autoStartup = "${yuki.kafka.dispatch.enabled:true}")
    public void onRecord(ConsumerRecord<String, String> record) {
        String eventIdRaw = header(record, "id");
        String eventTypeRaw = header(record, "eventType");
        String userIdHeader = header(record, "x-yuki-user-id");
        String traceId = header(record, "traceparent");
        String acquiredDedupKey = null;

        try {
            JsonNode payload = mapper.readTree(record.value());
            if (eventIdRaw == null || eventIdRaw.isBlank()) {
                eventIdRaw = textAny(payload, "eventId", "event_id");
            }
            if (eventTypeRaw == null || eventTypeRaw.isBlank()) {
                eventTypeRaw = textAny(payload, "eventType", "event_type");
            }
            String userIdRaw = (userIdHeader != null && !userIdHeader.isBlank())
                    ? userIdHeader
                    : textAny(payload, "userId", "user_id");
            String assistantIdRaw = textAny(payload, "assistantId", "assistant_id");
            if (assistantIdRaw == null || assistantIdRaw.isBlank()) {
                assistantIdRaw = record.key();
            }

            UUID eventId = (eventIdRaw == null || eventIdRaw.isBlank())
                    ? null
                    : UUID.fromString(eventIdRaw);
            UUID userId = UUID.fromString(DomainPreconditions.requireNonBlank(userIdRaw, "userId"));
            UUID assistantId = UUID.fromString(DomainPreconditions.requireNonBlank(assistantIdRaw, "assistantId"));
            EventType eventType = EventType.fromWireValue(eventTypeRaw);

            if (eventId != null) {
                String dedupKey = redisKeys.dispatchDedup(eventId);
                Boolean acquired = redis.opsForValue()
                        .setIfAbsent(dedupKey, "1", DEDUP_TTL);
                if (Boolean.FALSE.equals(acquired)) {
                    log.debug("Skipping duplicate assistant dispatch event {}", eventId);
                    return;
                }
                if (Boolean.TRUE.equals(acquired)) {
                    acquiredDedupKey = dedupKey;
                }
            }

            Map<String, String> mdc = new LinkedHashMap<>();
            mdc.put(LogFields.USER_ID, userId.toString());
            mdc.put(LogFields.ASSISTANT_ID, assistantId.toString());
            if (traceId != null && !traceId.isBlank()) {
                mdc.put(LogFields.TRACE_ID, traceId);
                String tp = traceId.contains("-") ? traceId : null;
                String normalizedId = (tp != null && tp.split("-").length >= 2) ? tp.split("-")[1] : traceId;
                OtelTemporalContextPropagator.setThreadTrace(normalizedId, tp);
            }
            try (LogContext ignored = LogContext.open(mdc)) {
                dispatch(eventId, eventType, userId, assistantId, payload);
            } finally {
                OtelTemporalContextPropagator.clearThreadTrace();
            }
        } catch (Exception ex) {
            if (acquiredDedupKey != null) {
                try {
                    redis.delete(acquiredDedupKey);
                } catch (RuntimeException delEx) {
                    log.warn("Failed to release dispatch dedup key {}: {}", acquiredDedupKey, delEx.getMessage());
                }
            }
            log.error("Failed to process assistant dispatch record key={} offset={}",
                    record.key(), record.offset(), ex);
            sendToDlq(record, ex);
        }
    }

    private void dispatch(
            UUID eventId,
            EventType eventType,
            UUID userId,
            UUID assistantId,
            JsonNode payload) {
        switch (eventType) {
            case ASSISTANT_SCHEDULE_SYNC -> {
                UUID scheduleId = UUID.fromString(DomainPreconditions.requireNonBlank(
                        textAny(payload, "scheduleId", "schedule_id"), "scheduleId"));
                String action = defaultIfBlank(textAny(payload, "action"), "upsert");
                scheduleSyncPort.syncSchedule(userId, assistantId, scheduleId, action);
            }
            case ASSISTANT_MESSAGE_CREATED, ASSISTANT_SCHEDULE_TRIGGERED, ASSISTANT_WEBHOOK_TRIGGERED -> {
                String defaultTrigger = switch (eventType) {
                    case ASSISTANT_SCHEDULE_TRIGGERED -> "schedule";
                    case ASSISTANT_WEBHOOK_TRIGGERED -> "webhook";
                    default -> "user_message";
                };
                int coalesceMs = intAny(payload, 0, "coalesceMs", "coalesce_ms");
                AssistantMessageSignal signal = new AssistantMessageSignal(
                        eventId == null ? "" : eventId.toString(),
                        textAny(payload, "runId", "run_id"),
                        textAny(payload, "messageId", "message_id"),
                        textAny(payload, "contentText", "content_text"),
                        defaultIfBlank(textAny(payload, "triggerType", "trigger_type"), defaultTrigger),
                        defaultIfBlank(textAny(payload, "scheduleNotice", "schedule_notice"), ""),
                        coalesceMs);
                dispatcher.signalWithStartMessage(userId, assistantId, signal);
            }
            case ASSISTANT_RUN_CANCEL -> {
                String runIdRaw = textAny(payload, "runId", "run_id");
                UUID runId = (runIdRaw == null || runIdRaw.isBlank()) ? null : UUID.fromString(runIdRaw);
                dispatcher.signalCancel(userId, assistantId, runId);
            }
            case ASSISTANT_COMPACT_REQUESTED -> dispatcher.signalCompact(userId, assistantId);
            case ASSISTANT_APPROVAL_DECIDED -> {
                ApprovalDecisionSignal decision = new ApprovalDecisionSignal(
                        textAny(payload, "approvalId", "approval_id"),
                        textAny(payload, "decision", "status"),
                        defaultIfBlank(textAny(payload, "comment", "decisionComment"), ""));
                dispatcher.signalApprovalDecision(userId, assistantId, decision);
            }
            case ASSISTANT_STEERING_INJECTED -> {
                String steeringText = textAny(payload, "contentText", "content_text", "text");
                if (steeringText != null && !steeringText.isBlank()) {
                    dispatcher.signalSteering(userId, assistantId, steeringText);
                }
            }
            default -> log.warn("Ignoring unsupported event type {} on {}", eventType, KafkaTopics.ASSISTANT_DISPATCH);
        }
    }

    private void sendToDlq(ConsumerRecord<String, String> record, Exception ex) {
        if (kafkaTemplate == null) {
            throw new IllegalStateException("Cannot route dispatch record to DLQ", ex);
        }
        ProducerRecord<String, String> dlq = new ProducerRecord<>(
                KafkaTopics.ASSISTANT_DISPATCH_DLQ,
                record.key(),
                record.value());
        record.headers().forEach(h -> dlq.headers().add(h));
        String errMsg = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
        dlq.headers().add("x-yuki-dlq-error", errMsg.getBytes(StandardCharsets.UTF_8));
        kafkaTemplate.send(dlq).join();
    }

    private static String header(ConsumerRecord<String, String> record, String name) {
        Header header = record.headers().lastHeader(name);
        if (header == null || header.value() == null) {
            return null;
        }
        return new String(header.value(), StandardCharsets.UTF_8);
    }

    private static String textAny(JsonNode node, String... fields) {
        if (node == null) {
            return null;
        }
        for (String field : fields) {
            JsonNode child = node.get(field);
            if (child != null && !child.isNull()) {
                return child.asString();
            }
        }
        return null;
    }

    private static int intAny(JsonNode node, int fallback, String... fields) {
        if (node == null) {
            return fallback;
        }
        for (String field : fields) {
            JsonNode child = node.get(field);
            if (child != null && child.isNumber()) {
                return child.asInt();
            }
        }
        return fallback;
    }

    private static String defaultIfBlank(String s, String fallback) {
        return (s == null || s.isBlank()) ? fallback : s;
    }
}
