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
import app.maltese.yuki.domain.memory.EpochSummary;
import app.maltese.yuki.domain.memory.EpochSummaryRepository;
import app.maltese.yuki.domain.memory.NewEpochSummaryChunk;
import app.maltese.yuki.domain.memory.SummaryChunker;
import app.maltese.yuki.domain.outbox.OutboxEvent;
import app.maltese.yuki.domain.outbox.OutboxRepository;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.ReasoningEffort;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Generates L3 Epoch Markdown summaries and chunks for a closed assistant epoch,
 * then emits a Debezium Outbox {@code memory.index} upsert event for Elasticsearch indexing.
 */
public final class EpochSummaryService {

    private static final String SUMMARY_PROMPT = """
            Summarize the completed conversation epoch into structured Markdown with clear # / ## section headings
            capturing key decisions, facts, deliverables, and open questions. Be concise and factual.
            """;

    private final LlmClient llmClient;
    private final AssistantRepository assistants;
    private final ContextRepository contexts;
    private final EpochSummaryRepository summaries;
    private final SummaryChunker chunker;
    private final OutboxRepository outbox;
    private final ObjectMapper mapper;

    public EpochSummaryService(
            LlmClient llmClient,
            AssistantRepository assistants,
            ContextRepository contexts,
            EpochSummaryRepository summaries,
            SummaryChunker chunker,
            OutboxRepository outbox,
            ObjectMapper mapper) {
        this.llmClient = DomainPreconditions.requireNonNull(llmClient, "llmClient");
        this.assistants = DomainPreconditions.requireNonNull(assistants, "assistants");
        this.contexts = DomainPreconditions.requireNonNull(contexts, "contexts");
        this.summaries = DomainPreconditions.requireNonNull(summaries, "summaries");
        this.chunker = DomainPreconditions.requireNonNull(chunker, "chunker");
        this.outbox = outbox;
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
    }

    public Optional<EpochSummary> summarizeEpoch(UUID userId, UUID assistantId, int epoch) {
        Optional<Assistant> assistantOpt = assistants.findById(userId, assistantId);
        if (assistantOpt.isEmpty()) {
            return Optional.empty();
        }
        List<ContextItem> items = contexts.listEpochItems(assistantId, epoch);
        if (items.isEmpty()) {
            return Optional.empty();
        }

        StringBuilder transcript = new StringBuilder();
        int sourceTokens = 0;
        Instant timeFrom = items.get(0).createdAt();
        Instant timeTo = items.get(items.size() - 1).createdAt();
        for (ContextItem item : items) {
            sourceTokens += item.tokenCount();
            if (!item.searchText().isBlank()) {
                transcript.append('[').append(item.itemType().wireValue()).append("] ")
                        .append(item.searchText()).append('\n');
            }
        }
        EpochSummary pending = summaries.upsertPending(userId, assistantId, epoch, sourceTokens, timeFrom, timeTo);

        try {
            Assistant assistant = assistantOpt.get();
            UUID runId = UuidV7.next();
            LlmResponse response = llmClient.streamResponse(new LlmRequest(
                    assistant.modelName(),
                    SUMMARY_PROMPT,
                    List.of(LlmInputItem.userText(transcript.toString())),
                    List.of(),
                    4096,
                    ReasoningEffort.NONE,
                    "epoch-summary:" + assistantId + ":" + epoch,
                    false,
                    userId,
                    assistantId,
                    runId,
                    0,
                    "epoch_summary",
                    false,
                    "summary:" + assistantId + ":" + epoch), LlmStreamListener.NOOP);

            String md = extractOutputText(response).trim();
            if (md.isBlank()) {
                summaries.markFailed(pending.id(), "Empty summary generated");
                return Optional.empty();
            }
            String plain = md.replaceAll("(?m)^#{1,6}\\s*", "").trim();
            String lang = containsCjk(plain) ? "zh" : "en";
            List<NewEpochSummaryChunk> chunks = chunker.chunk(md, lang);
            EpochSummary ready = summaries.saveReadyWithChunks(
                    pending.id(), md, plain, lang, TokenEstimator.estimateText(plain), assistant.modelName(), chunks);

            if (outbox != null) {
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("docType", "summary");
                payload.put("userId", userId.toString());
                payload.put("assistantId", assistantId.toString());
                payload.put("summaryId", ready.id().toString());
                payload.put("epoch", epoch);
                outbox.publish(new OutboxEvent(
                        UuidV7.next(),
                        KafkaTopics.AGGREGATE_MEMORY_INDEX,
                        ready.id().toString(),
                        KafkaPartitionKeys.forAssistant(assistantId),
                        EventType.MEMORY_INDEX_UPSERT,
                        SchemaVersion.V1,
                        userId,
                        "",
                        mapper.writeValueAsString(payload)));
            }
            return Optional.of(ready);
        } catch (RuntimeException ex) {
            summaries.markFailed(pending.id(), ex.getMessage());
            throw ex;
        }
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

    private static boolean containsCjk(String text) {
        return text.codePoints().anyMatch(cp -> cp >= 0x4E00 && cp <= 0x9FFF);
    }
}
