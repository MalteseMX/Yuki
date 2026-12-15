package app.maltese.yuki.agent.memory;

import app.maltese.yuki.common.id.UuidV7;
import app.maltese.yuki.common.crypto.TokenEstimator;
import app.maltese.yuki.common.event.EventType;
import app.maltese.yuki.common.event.SchemaVersion;
import app.maltese.yuki.common.kafka.KafkaPartitionKeys;
import app.maltese.yuki.common.kafka.KafkaTopics;
import app.maltese.yuki.domain.agent.ContextItem;
import app.maltese.yuki.domain.agent.ContextRepository;
import app.maltese.yuki.domain.assistant.Assistant;
import app.maltese.yuki.domain.assistant.AssistantRepository;
import app.maltese.yuki.domain.llm.LlmClient;
import app.maltese.yuki.domain.llm.LlmContentPart;
import app.maltese.yuki.domain.llm.LlmInputItem;
import app.maltese.yuki.domain.llm.LlmRequest;
import app.maltese.yuki.domain.llm.LlmResponse;
import app.maltese.yuki.domain.llm.LlmStreamListener;
import app.maltese.yuki.domain.memory.CoreMemoryAuthor;
import app.maltese.yuki.domain.memory.CoreMemoryRepository;
import app.maltese.yuki.domain.memory.EpisodicMemory;
import app.maltese.yuki.domain.memory.EpisodicMemoryRepository;
import app.maltese.yuki.domain.memory.NewEpisodicMemory;
import app.maltese.yuki.domain.outbox.OutboxEvent;
import app.maltese.yuki.domain.outbox.OutboxRepository;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.ReasoningEffort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Post-turn asynchronous memory curator extracting durable L1 Core Memory updates and
 * L2 Episodic Memories per assistant, protected by a PostgreSQL per-assistant advisory lock
 * ({@code pg_advisory_xact_lock}) and reusing the assistant's top-30 existing tags.
 */
public final class MemoryCurator {

    private static final Logger log = LoggerFactory.getLogger(MemoryCurator.class);

    private static final String CURATOR_PROMPT = """
            You are a personal memory curator. Given recent conversation turns and existing top tags,
            extract only durable, non-trivial facts or preferences worth remembering long-term.
            Respond ONLY with valid JSON:
            {
              "coreUpserts": [{"section": "preferences", "key": "k", "value": "v"}],
              "episodic": [{"content": "fact", "tags": ["tag1"], "importance": 3, "supersedesId": null}]
            }
            Return empty arrays when nothing durable should be recorded.
            """;

    private final LlmClient llmClient;
    private final AssistantRepository assistants;
    private final ContextRepository contexts;
    private final CoreMemoryRepository coreMemory;
    private final EpisodicMemoryRepository episodicMemory;
    private final OutboxRepository outbox;
    private final ObjectMapper mapper;

    public MemoryCurator(
            LlmClient llmClient,
            AssistantRepository assistants,
            ContextRepository contexts,
            CoreMemoryRepository coreMemory,
            EpisodicMemoryRepository episodicMemory,
            OutboxRepository outbox,
            ObjectMapper mapper) {
        this.llmClient = DomainPreconditions.requireNonNull(llmClient, "llmClient");
        this.assistants = DomainPreconditions.requireNonNull(assistants, "assistants");
        this.contexts = DomainPreconditions.requireNonNull(contexts, "contexts");
        this.coreMemory = DomainPreconditions.requireNonNull(coreMemory, "coreMemory");
        this.episodicMemory = DomainPreconditions.requireNonNull(episodicMemory, "episodicMemory");
        this.outbox = outbox;
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
    }

    public int curateAfterRun(UUID userId, UUID assistantId, UUID runId) {
        Optional<Assistant> assistantOpt = assistants.findById(userId, assistantId);
        if (assistantOpt.isEmpty()) {
            return 0;
        }
        Assistant assistant = assistantOpt.get();
        List<ContextItem> items = contexts.listEpochItems(assistantId, assistant.currentEpoch());
        if (items.isEmpty()) {
            return 0;
        }

        // Take up to the last 16 searchable items from the current epoch as curator input.
        int start = Math.max(0, items.size() - 16);
        StringBuilder transcript = new StringBuilder();
        for (int i = start; i < items.size(); i++) {
            ContextItem item = items.get(i);
            if (!item.searchText().isBlank()) {
                transcript.append('[').append(item.itemType().wireValue()).append("] ")
                        .append(item.searchText()).append('\n');
            }
        }
        if (transcript.isEmpty()) {
            return 0;
        }

        List<String> topTags = episodicMemory.listTopTags(userId, assistantId, 30);
        String userPrompt = "Existing top tags (reuse where applicable): " + topTags + "\n\nRecent transcript:\n" + transcript;

        LlmResponse response = llmClient.streamResponse(new LlmRequest(
                assistant.modelName(),
                CURATOR_PROMPT,
                List.of(LlmInputItem.userText(userPrompt)),
                List.of(),
                2048,
                ReasoningEffort.NONE,
                "curator:" + assistantId,
                false,
                userId,
                assistantId,
                runId,
                0,
                "memory_curator",
                false,
                "curate:" + runId), LlmStreamListener.NOOP);

        String raw = extractJsonObject(extractOutputText(response));
        if (raw.isBlank()) {
            return 0;
        }

        JsonNode parsed;
        try {
            parsed = mapper.readTree(raw);
        } catch (RuntimeException ex) {
            log.warn("MemoryCurator produced non-JSON output for assistant {}: {}", assistantId, ex.getMessage());
            return 0;
        }

        int[] written = {0};
        episodicMemory.withAssistantAdvisoryLock(assistantId, () -> {
            JsonNode coreUpserts = parsed.get("coreUpserts");
            if (coreUpserts != null && coreUpserts.isArray()) {
                for (JsonNode entry : coreUpserts) {
                    String section = text(entry, "section");
                    String key = text(entry, "key");
                    String val = text(entry, "value");
                    if (!section.isBlank() && !key.isBlank() && !val.isBlank()) {
                        coreMemory.upsertEntry(
                                userId, assistantId, section, null, key, val,
                                CoreMemoryAuthor.MEMORY_CURATOR, runId, null);
                        written[0]++;
                    }
                }
            }

            JsonNode episodics = parsed.get("episodic");
            if (episodics != null && episodics.isArray()) {
                for (JsonNode ep : episodics) {
                    String content = text(ep, "content");
                    if (content.isBlank()) {
                        continue;
                    }
                    List<String> tags = new ArrayList<>();
                    JsonNode tagsNode = ep.get("tags");
                    if (tagsNode != null && tagsNode.isArray()) {
                        for (JsonNode t : tagsNode) {
                            if (t != null && t.isString() && !t.asString().isBlank()) {
                                tags.add(t.asString().trim());
                            }
                        }
                    }
                    int importance = ep.has("importance") && ep.get("importance").isNumber()
                            ? ep.get("importance").asInt()
                            : 3;
                    UUID supersedesId = parseUuidOrNull(text(ep, "supersedesId"));
                    EpisodicMemory saved = episodicMemory.create(new NewEpisodicMemory(
                            userId, assistantId, runId, content, tags, importance, supersedesId));
                    written[0]++;
                    publishEpisodicIndexEvent(saved);
                    if (supersedesId != null) {
                        publishDeleteIndexEvent(userId, assistantId, "episodic", supersedesId.toString());
                    }
                }
            }
        });
        return written[0];
    }

    private void publishEpisodicIndexEvent(EpisodicMemory memory) {
        if (outbox == null) {
            return;
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("docType", "episodic");
        payload.put("userId", memory.userId().toString());
        payload.put("assistantId", memory.assistantId().toString());
        payload.put("memoryId", memory.id().toString());
        outbox.publish(new OutboxEvent(
                UuidV7.next(),
                KafkaTopics.AGGREGATE_MEMORY_INDEX,
                memory.id().toString(),
                KafkaPartitionKeys.forAssistant(memory.assistantId()),
                EventType.MEMORY_INDEX_UPSERT,
                SchemaVersion.V1,
                memory.userId(),
                "",
                mapper.writeValueAsString(payload)));
    }

    private void publishDeleteIndexEvent(UUID userId, UUID assistantId, String docType, String docId) {
        if (outbox == null) {
            return;
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("docType", docType);
        payload.put("userId", userId.toString());
        payload.put("assistantId", assistantId.toString());
        payload.put("docId", docId);
        outbox.publish(new OutboxEvent(
                UuidV7.next(),
                KafkaTopics.AGGREGATE_MEMORY_INDEX,
                docId,
                KafkaPartitionKeys.forAssistant(assistantId),
                EventType.MEMORY_INDEX_DELETE,
                SchemaVersion.V1,
                userId,
                "",
                mapper.writeValueAsString(payload)));
    }

    private static String extractOutputText(LlmResponse response) {
        if (response == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (LlmInputItem item : response.outputItems()) {
            if ("message".equals(item.type())) {
                for (LlmContentPart part : item.content()) {
                    if (part.text() != null && !part.text().isBlank()) {
                        if (!sb.isEmpty()) {
                            sb.append('\n');
                        }
                        sb.append(part.text());
                    }
                }
            }
        }
        return sb.toString();
    }

    private static String extractJsonObject(String raw) {
        if (raw == null) {
            return "";
        }
        int start = raw.indexOf('{');
        int end = raw.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return "";
        }
        return raw.substring(start, end + 1);
    }

    private static String text(JsonNode node, String field) {
        JsonNode c = node == null ? null : node.get(field);
        return (c == null || c.isNull()) ? "" : c.asString().trim();
    }

    private static UUID parseUuidOrNull(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(raw.trim());
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }
}
