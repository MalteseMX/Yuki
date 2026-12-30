package app.maltese.yuki.worker.push;

import app.maltese.yuki.common.kafka.KafkaConsumerGroups;
import app.maltese.yuki.common.kafka.KafkaTopics;
import app.maltese.yuki.common.redis.RedisKeys;
import app.maltese.yuki.domain.account.UserDevice;
import app.maltese.yuki.domain.account.UserDeviceRepository;
import app.maltese.yuki.domain.assistant.Assistant;
import app.maltese.yuki.domain.assistant.AssistantRepository;
import app.maltese.yuki.domain.shared.DomainPreconditions;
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
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Consumes Debezium CDC Outbox events from {@code yuki.push.outbound}, enforces idempotency,
 * resolves active mobile push tokens from {@code user_devices}, and delivers via {@link PushDeliveryClient}.
 */
@Component
public class PushOutboundConsumer {

    private static final Logger log = LoggerFactory.getLogger(PushOutboundConsumer.class);
    private static final Duration DEDUP_TTL = Duration.ofHours(24);

    private final UserDeviceRepository deviceRepo;
    private final AssistantRepository assistantRepo;
    private final PushDeliveryClient deliveryClient;
    private final StringRedisTemplate redis;
    private final RedisKeys redisKeys;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper mapper;

    public PushOutboundConsumer(
            UserDeviceRepository deviceRepo,
            AssistantRepository assistantRepo,
            PushDeliveryClient deliveryClient,
            StringRedisTemplate redis,
            RedisKeys redisKeys,
            KafkaTemplate<String, String> kafkaTemplate,
            ObjectMapper mapper) {
        this.deviceRepo = DomainPreconditions.requireNonNull(deviceRepo, "deviceRepo");
        this.assistantRepo = DomainPreconditions.requireNonNull(assistantRepo, "assistantRepo");
        this.deliveryClient = deliveryClient == null ? PushDeliveryClient.noop() : deliveryClient;
        this.redis = DomainPreconditions.requireNonNull(redis, "redis");
        this.redisKeys = DomainPreconditions.requireNonNull(redisKeys, "redisKeys");
        this.kafkaTemplate = kafkaTemplate;
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
    }

    @KafkaListener(
            topics = KafkaTopics.PUSH_OUTBOUND,
            groupId = KafkaConsumerGroups.PUSH_SENDER,
            autoStartup = "${yuki.kafka.push.enabled:true}")
    public void onRecord(ConsumerRecord<String, String> record) {
        String eventIdRaw = header(record, "id");
        String acquiredDedupKey = null;
        try {
            JsonNode payload = mapper.readTree(record.value());
            if (eventIdRaw == null || eventIdRaw.isBlank()) {
                eventIdRaw = text(payload, "eventId");
            }
            UUID eventId = (eventIdRaw == null || eventIdRaw.isBlank()) ? null : UUID.fromString(eventIdRaw);
            if (eventId != null) {
                String dedupKey = redisKeys.pushDedup(eventId);
                Boolean acquired = redis.opsForValue().setIfAbsent(dedupKey, "1", DEDUP_TTL);
                if (Boolean.FALSE.equals(acquired)) {
                    log.debug("Skipping duplicate push outbound event {}", eventId);
                    return;
                }
                if (Boolean.TRUE.equals(acquired)) {
                    acquiredDedupKey = dedupKey;
                }
            }

            UUID userId = UUID.fromString(DomainPreconditions.requireNonBlank(text(payload, "userId"), "userId"));
            UUID assistantId = UUID.fromString(DomainPreconditions.requireNonBlank(text(payload, "assistantId"), "assistantId"));
            String preview = text(payload, "preview");
            String messageId = text(payload, "messageId");

            List<String> tokens = deviceRepo.listByUser(userId).stream()
                    .map(UserDevice::pushToken)
                    .filter(t -> t != null && !t.isBlank())
                    .distinct()
                    .toList();
            if (tokens.isEmpty()) {
                return;
            }

            String title = assistantRepo.findById(userId, assistantId)
                    .map(Assistant::name)
                    .orElse("Yuki");
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("assistantId", assistantId.toString());
            if (messageId != null) {
                data.put("messageId", messageId);
            }
            deliveryClient.sendBatch(tokens, title, preview == null ? "" : preview, data);
        } catch (Exception ex) {
            if (acquiredDedupKey != null) {
                try {
                    redis.delete(acquiredDedupKey);
                } catch (RuntimeException delEx) {
                    log.warn("Failed to release push dedup key {}: {}", acquiredDedupKey, delEx.getMessage());
                }
            }
            log.error("Failed to process push outbound record key={} offset={}", record.key(), record.offset(), ex);
            sendToDlq(record, ex);
        }
    }

    private void sendToDlq(ConsumerRecord<String, String> record, Exception ex) {
        if (kafkaTemplate == null) {
            throw new IllegalStateException("Cannot route push record to DLQ", ex);
        }
        ProducerRecord<String, String> dlq = new ProducerRecord<>(
                KafkaTopics.PUSH_OUTBOUND_DLQ, record.key(), record.value());
        record.headers().forEach(h -> dlq.headers().add(h));
        String errMsg = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
        dlq.headers().add("x-yuki-dlq-error", errMsg.getBytes(StandardCharsets.UTF_8));
        kafkaTemplate.send(dlq).join();
    }

    private static String header(ConsumerRecord<String, String> record, String name) {
        Header header = record.headers().lastHeader(name);
        return (header == null || header.value() == null)
                ? null
                : new String(header.value(), StandardCharsets.UTF_8);
    }

    private static String text(JsonNode node, String field) {
        JsonNode c = node == null ? null : node.get(field);
        return (c == null || c.isNull()) ? null : c.asString();
    }
}
