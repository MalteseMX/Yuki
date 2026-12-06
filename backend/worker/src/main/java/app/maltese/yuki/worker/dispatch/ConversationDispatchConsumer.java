package app.maltese.yuki.worker.dispatch;

import app.maltese.yuki.common.event.EventType;
import app.maltese.yuki.common.kafka.KafkaConsumerGroups;
import app.maltese.yuki.common.kafka.KafkaTopics;
import app.maltese.yuki.common.logging.LogContext;
import app.maltese.yuki.common.logging.LogFields;
import app.maltese.yuki.common.redis.RedisKeys;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.worker.temporal.ConversationMessageSignal;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.Header;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
 * Consumes Debezium CDC Outbox events from {@code yuki.conversation.dispatch},
 * enforces Redis {@code event_id} idempotency, dispatches into Temporal {@code ConversationLoopWorkflow},
 * and routes unrecoverable records to {@code yuki.conversation.dispatch.dlq}.
 */
@Component
public class ConversationDispatchConsumer {

    private static final Logger log = LoggerFactory.getLogger(ConversationDispatchConsumer.class);
    private static final Duration DEDUP_TTL = Duration.ofHours(24);

    private final ConversationWorkflowDispatcher dispatcher;
    private final StringRedisTemplate redis;
    private final RedisKeys redisKeys;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper mapper;

    public ConversationDispatchConsumer(
            ConversationWorkflowDispatcher dispatcher,
            StringRedisTemplate redis,
            RedisKeys redisKeys,
            KafkaTemplate<String, String> kafkaTemplate,
            ObjectMapper mapper) {
        this.dispatcher = DomainPreconditions.requireNonNull(dispatcher, "dispatcher");
        this.redis = DomainPreconditions.requireNonNull(redis, "redis");
        this.redisKeys = DomainPreconditions.requireNonNull(redisKeys, "redisKeys");
        this.kafkaTemplate = kafkaTemplate;
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
    }

    @KafkaListener(
            topics = KafkaTopics.CONVERSATION_DISPATCH,
            groupId = KafkaConsumerGroups.CONVERSATION_DISPATCHER,
            autoStartup = "${yuki.kafka.dispatch.enabled:true}")
    public void onRecord(ConsumerRecord<String, String> record) {
        String eventIdRaw = header(record, "id");
        String eventTypeRaw = header(record, "eventType");
        String userIdHeader = header(record, "x-yuki-user-id");
        String traceId = header(record, "traceparent");

        try {
            JsonNode payload = mapper.readTree(record.value());
            if (eventIdRaw == null || eventIdRaw.isBlank()) {
                eventIdRaw = text(payload, "event_id");
            }
            if (eventTypeRaw == null || eventTypeRaw.isBlank()) {
                eventTypeRaw = text(payload, "event_type");
            }
            String userIdRaw = (userIdHeader != null && !userIdHeader.isBlank())
                    ? userIdHeader
                    : text(payload, "user_id");
            String convIdRaw = text(payload, "conversation_id");
            if (convIdRaw == null || convIdRaw.isBlank()) {
                convIdRaw = record.key();
            }

            UUID eventId = eventIdRaw == null || eventIdRaw.isBlank()
                    ? null
                    : UUID.fromString(eventIdRaw);
            UUID userId = UUID.fromString(DomainPreconditions.requireNonBlank(userIdRaw, "user_id"));
            UUID conversationId = UUID.fromString(DomainPreconditions.requireNonBlank(convIdRaw, "conversation_id"));
            EventType eventType = EventType.fromWireValue(eventTypeRaw);

            if (eventId != null) {
                Boolean acquired = redis.opsForValue()
                        .setIfAbsent(redisKeys.dispatchDedup(eventId), "1", DEDUP_TTL);
                if (Boolean.FALSE.equals(acquired)) {
                    log.debug("Skipping duplicate conversation dispatch event {}", eventId);
                    return;
                }
            }

            Map<String, String> mdc = new LinkedHashMap<>();
            mdc.put(LogFields.USER_ID, userId.toString());
            mdc.put(LogFields.CONVERSATION_ID, conversationId.toString());
            if (traceId != null && !traceId.isBlank()) {
                mdc.put(LogFields.TRACE_ID, traceId);
            }
            try (LogContext ignored = LogContext.open(mdc)) {
                dispatch(eventId, eventType, userId, conversationId, payload);
            }
        } catch (Exception ex) {
            log.error("Failed to process conversation dispatch record key={} offset={}",
                    record.key(), record.offset(), ex);
            sendToDlq(record, ex);
        }
    }

    private void dispatch(
            UUID eventId,
            EventType eventType,
            UUID userId,
            UUID conversationId,
            JsonNode payload) {
        switch (eventType) {
            case CONVERSATION_MESSAGE_CREATED -> {
                ConversationMessageSignal signal = new ConversationMessageSignal(
                        eventId == null ? "" : eventId.toString(),
                        text(payload, "run_id"),
                        text(payload, "message_id"),
                        text(payload, "content_text"),
                        defaultIfBlank(text(payload, "trigger_type"), "user_message"),
                        defaultIfBlank(text(payload, "schedule_notice"), ""));
                dispatcher.signalWithStartMessage(userId, conversationId, signal);
            }
            case CONVERSATION_RUN_CANCEL -> {
                String runIdRaw = text(payload, "run_id");
                UUID runId = (runIdRaw == null || runIdRaw.isBlank()) ? null : UUID.fromString(runIdRaw);
                dispatcher.signalCancel(userId, conversationId, runId);
            }
            case CONVERSATION_COMPACT_REQUESTED -> dispatcher.signalCompact(userId, conversationId);
            default -> log.warn("Ignoring unsupported event type {} on {}", eventType, KafkaTopics.CONVERSATION_DISPATCH);
        }
    }

    private void sendToDlq(ConsumerRecord<String, String> record, Exception ex) {
        if (kafkaTemplate == null) {
            return;
        }
        ProducerRecord<String, String> dlq = new ProducerRecord<>(
                KafkaTopics.CONVERSATION_DISPATCH_DLQ,
                record.key(),
                record.value());
        record.headers().forEach(h -> dlq.headers().add(h));
        String errMsg = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
        dlq.headers().add("x-yuki-dlq-error", errMsg.getBytes(StandardCharsets.UTF_8));
        kafkaTemplate.send(dlq);
    }

    private static String header(ConsumerRecord<String, String> record, String name) {
        Header header = record.headers().lastHeader(name);
        if (header == null || header.value() == null) {
            return null;
        }
        return new String(header.value(), StandardCharsets.UTF_8);
    }

    private static String text(JsonNode node, String field) {
        if (node == null) {
            return null;
        }
        JsonNode child = node.get(field);
        return (child == null || child.isNull()) ? null : child.asString();
    }

    private static String defaultIfBlank(String s, String fallback) {
        return (s == null || s.isBlank()) ? fallback : s;
    }
}
