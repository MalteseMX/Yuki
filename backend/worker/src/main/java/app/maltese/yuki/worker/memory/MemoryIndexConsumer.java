package app.maltese.yuki.worker.memory;

import app.maltese.yuki.common.event.EventType;
import app.maltese.yuki.common.kafka.KafkaConsumerGroups;
import app.maltese.yuki.common.kafka.KafkaTopics;
import app.maltese.yuki.common.redis.RedisKeys;
import app.maltese.yuki.domain.memory.EmbeddingPort;
import app.maltese.yuki.domain.memory.EpisodicMemory;
import app.maltese.yuki.domain.memory.EpisodicMemoryRepository;
import app.maltese.yuki.domain.memory.EpochSummaryChunk;
import app.maltese.yuki.domain.memory.EpochSummaryRepository;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.memory.ElasticsearchMemoryClient;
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

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Consumes Debezium CDC Outbox events from {@code yuki.memory.index}, computes OpenAI embeddings,
 * bulk indexes into Elasticsearch 8 with per-assistant routing, and routes failures to DLQ.
 */
@Component
public class MemoryIndexConsumer {

    private static final Logger log = LoggerFactory.getLogger(MemoryIndexConsumer.class);
    private static final Duration DEDUP_TTL = Duration.ofHours(24);

    private final ElasticsearchMemoryClient esClient;
    private final EmbeddingPort embeddingPort;
    private final EpisodicMemoryRepository episodicRepo;
    private final EpochSummaryRepository summaryRepo;
    private final StringRedisTemplate redis;
    private final RedisKeys redisKeys;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper mapper;

    @Autowired
    public MemoryIndexConsumer(
            ObjectProvider<ElasticsearchMemoryClient> esClientProvider,
            EmbeddingPort embeddingPort,
            EpisodicMemoryRepository episodicRepo,
            EpochSummaryRepository summaryRepo,
            StringRedisTemplate redis,
            RedisKeys redisKeys,
            KafkaTemplate<String, String> kafkaTemplate,
            ObjectMapper mapper) {
        this(esClientProvider.getIfAvailable(), embeddingPort, episodicRepo, summaryRepo,
                redis, redisKeys, kafkaTemplate, mapper);
    }

    public MemoryIndexConsumer(
            ElasticsearchMemoryClient esClient,
            EmbeddingPort embeddingPort,
            EpisodicMemoryRepository episodicRepo,
            EpochSummaryRepository summaryRepo,
            StringRedisTemplate redis,
            RedisKeys redisKeys,
            KafkaTemplate<String, String> kafkaTemplate,
            ObjectMapper mapper) {
        this.esClient = esClient;
        this.embeddingPort = embeddingPort == null ? EmbeddingPort.noop() : embeddingPort;
        this.episodicRepo = DomainPreconditions.requireNonNull(episodicRepo, "episodicRepo");
        this.summaryRepo = DomainPreconditions.requireNonNull(summaryRepo, "summaryRepo");
        this.redis = DomainPreconditions.requireNonNull(redis, "redis");
        this.redisKeys = DomainPreconditions.requireNonNull(redisKeys, "redisKeys");
        this.kafkaTemplate = kafkaTemplate;
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
    }

    @KafkaListener(
            topics = KafkaTopics.MEMORY_INDEX,
            groupId = KafkaConsumerGroups.MEMORY_INDEXER,
            autoStartup = "${yuki.kafka.memory.enabled:true}")
    public void onRecord(ConsumerRecord<String, String> record) {
        if (esClient == null) {
            return;
        }
        String eventIdRaw = header(record, "id");
        String eventTypeRaw = header(record, "eventType");
        try {
            JsonNode payload = mapper.readTree(record.value());
            if (eventIdRaw == null || eventIdRaw.isBlank()) {
                eventIdRaw = text(payload, "eventId");
            }
            if (eventTypeRaw == null || eventTypeRaw.isBlank()) {
                eventTypeRaw = text(payload, "eventType");
            }
            UUID eventId = (eventIdRaw == null || eventIdRaw.isBlank()) ? null : UUID.fromString(eventIdRaw);
            EventType eventType = EventType.fromWireValue(eventTypeRaw);

            if (eventId != null) {
                Boolean acquired = redis.opsForValue().setIfAbsent(redisKeys.dispatchDedup(eventId), "1", DEDUP_TTL);
                if (Boolean.FALSE.equals(acquired)) {
                    log.debug("Skipping duplicate memory index event {}", eventId);
                    return;
                }
            }

            handle(eventType, payload);
        } catch (Exception ex) {
            log.error("Failed to process memory index record key={} offset={}", record.key(), record.offset(), ex);
            sendToDlq(record, ex);
        }
    }

    private void handle(EventType eventType, JsonNode payload) throws IOException {
        String docType = text(payload, "docType");
        UUID userId = UUID.fromString(DomainPreconditions.requireNonBlank(text(payload, "userId"), "userId"));
        UUID assistantId = UUID.fromString(DomainPreconditions.requireNonBlank(text(payload, "assistantId"), "assistantId"));

        if (eventType == EventType.MEMORY_INDEX_DELETE) {
            String docId = DomainPreconditions.requireNonBlank(text(payload, "docId"), "docId");
            String alias = switch (docType) {
                case "summary" -> ElasticsearchMemoryClient.ALIAS_SUMMARY;
                case "context" -> ElasticsearchMemoryClient.ALIAS_CONTEXT;
                default -> ElasticsearchMemoryClient.ALIAS_EPISODIC;
            };
            esClient.deleteDocument(alias, assistantId, docId);
            return;
        }

        if (eventType == EventType.MEMORY_INDEX_UPSERT) {
            switch (docType) {
                case "episodic" -> {
                    UUID memoryId = UUID.fromString(DomainPreconditions.requireNonBlank(text(payload, "memoryId"), "memoryId"));
                    Optional<EpisodicMemory> memOpt = episodicRepo.findById(userId, memoryId);
                    if (memOpt.isEmpty()) {
                        return;
                    }
                    EpisodicMemory mem = memOpt.get();
                    float[] vec = embeddingPort.embed(mem.content()).orElse(null);
                    esClient.upsertEpisodic(mem, vec);
                }
                case "summary" -> {
                    UUID summaryId = UUID.fromString(DomainPreconditions.requireNonBlank(text(payload, "summaryId"), "summaryId"));
                    List<EpochSummaryChunk> chunks = summaryRepo.listChunksBySummary(summaryId);
                    if (chunks.isEmpty()) {
                        return;
                    }
                    List<float[]> vectors = new ArrayList<>(chunks.size());
                    for (EpochSummaryChunk chunk : chunks) {
                        vectors.add(embeddingPort.embed(chunk.contentText()).orElse(null));
                    }
                    esClient.upsertSummaryChunks(chunks, vectors);
                    summaryRepo.markIndexed(summaryId, Instant.now());
                }
                default -> log.warn("Unsupported memory index docType '{}'", docType);
            }
        }
    }

    private void sendToDlq(ConsumerRecord<String, String> record, Exception ex) {
        if (kafkaTemplate == null) {
            return;
        }
        ProducerRecord<String, String> dlq = new ProducerRecord<>(
                KafkaTopics.MEMORY_INDEX_DLQ, record.key(), record.value());
        record.headers().forEach(h -> dlq.headers().add(h));
        String errMsg = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
        dlq.headers().add("x-yuki-dlq-error", errMsg.getBytes(StandardCharsets.UTF_8));
        kafkaTemplate.send(dlq);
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
