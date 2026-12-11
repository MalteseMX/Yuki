package app.maltese.yuki.memory;

import app.maltese.yuki.domain.agent.ContextItem;
import app.maltese.yuki.domain.agent.ContextRepository;
import app.maltese.yuki.domain.memory.EmbeddingPort;
import app.maltese.yuki.domain.memory.EpisodicMemory;
import app.maltese.yuki.domain.memory.EpisodicMemoryRepository;
import app.maltese.yuki.domain.memory.EpochSummaryChunk;
import app.maltese.yuki.domain.memory.EpochSummaryRepository;
import app.maltese.yuki.domain.memory.MemorySearchHit;
import app.maltese.yuki.domain.memory.MemorySearchPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Per-assistant hybrid memory retriever combining Elasticsearch 8 (BM25 + kNN) via deterministic
 * {@link RrfRanker}, with automatic fallback to PostgreSQL repositories when Elasticsearch is
 * disabled or temporarily unavailable.
 */
public final class HybridMemoryRetriever implements MemorySearchPort {

    private static final Logger log = LoggerFactory.getLogger(HybridMemoryRetriever.class);

    private final ElasticsearchMemoryClient esClient;
    private final EmbeddingPort embeddingPort;
    private final EpisodicMemoryRepository episodicRepo;
    private final EpochSummaryRepository summaryRepo;
    private final ContextRepository contextRepo;

    public HybridMemoryRetriever(
            ElasticsearchMemoryClient esClient,
            EmbeddingPort embeddingPort,
            EpisodicMemoryRepository episodicRepo,
            EpochSummaryRepository summaryRepo,
            ContextRepository contextRepo) {
        this.esClient = esClient;
        this.embeddingPort = embeddingPort == null ? EmbeddingPort.noop() : embeddingPort;
        this.episodicRepo = episodicRepo;
        this.summaryRepo = summaryRepo;
        this.contextRepo = contextRepo;
    }

    @Override
    public List<MemorySearchHit> searchMemories(UUID userId, UUID assistantId, String query, int topK) {
        if (query == null || query.isBlank()) {
            return List.of();
        }
        int bounded = Math.max(1, Math.min(30, topK <= 0 ? 10 : topK));
        if (esClient != null) {
            try {
                Optional<float[]> vec = embeddingPort.embed(query);
                List<List<MemorySearchHit>> lists = new ArrayList<>();
                lists.add(esClient.searchBm25(
                        ElasticsearchMemoryClient.ALIAS_EPISODIC, "episodic", userId, assistantId, query, true, bounded));
                lists.add(esClient.searchBm25(
                        ElasticsearchMemoryClient.ALIAS_SUMMARY, "summary", userId, assistantId, query, false, bounded));
                if (vec.isPresent()) {
                    lists.add(esClient.searchKnn(
                            ElasticsearchMemoryClient.ALIAS_EPISODIC, "episodic", userId, assistantId, vec.get(), true, bounded));
                    lists.add(esClient.searchKnn(
                            ElasticsearchMemoryClient.ALIAS_SUMMARY, "summary", userId, assistantId, vec.get(), false, bounded));
                }
                List<MemorySearchHit> fused = RrfRanker.fuse(lists, bounded);
                if (!fused.isEmpty()) {
                    return fused;
                }
            } catch (Exception ex) {
                log.warn("Elasticsearch memory search failed for assistant {} (falling back to PostgreSQL): {}",
                        assistantId, ex.getMessage());
            }
        }
        return fallbackPgMemories(userId, assistantId, query, bounded);
    }

    @Override
    public List<MemorySearchHit> searchConversationDetails(UUID userId, UUID assistantId, String query, int topK) {
        if (query == null || query.isBlank()) {
            return List.of();
        }
        int bounded = Math.max(1, Math.min(30, topK <= 0 ? 10 : topK));
        if (esClient != null) {
            try {
                Optional<float[]> vec = embeddingPort.embed(query);
                List<List<MemorySearchHit>> lists = new ArrayList<>();
                lists.add(esClient.searchBm25(
                        ElasticsearchMemoryClient.ALIAS_CONTEXT, "context", userId, assistantId, query, false, bounded));
                if (vec.isPresent()) {
                    lists.add(esClient.searchKnn(
                            ElasticsearchMemoryClient.ALIAS_CONTEXT, "context", userId, assistantId, vec.get(), false, bounded));
                }
                List<MemorySearchHit> fused = RrfRanker.fuse(lists, bounded);
                if (!fused.isEmpty()) {
                    return fused;
                }
            } catch (Exception ex) {
                log.warn("Elasticsearch context search failed for assistant {} (falling back to PostgreSQL): {}",
                        assistantId, ex.getMessage());
            }
        }
        return fallbackPgContext(userId, assistantId, query, bounded);
    }

    private List<MemorySearchHit> fallbackPgMemories(UUID userId, UUID assistantId, String query, int topK) {
        List<MemorySearchHit> episodicHits = new ArrayList<>();
        if (episodicRepo != null) {
            List<EpisodicMemory> rows = episodicRepo.searchActiveByText(userId, assistantId, query, topK);
            for (int i = 0; i < rows.size(); i++) {
                EpisodicMemory m = rows.get(i);
                episodicHits.add(new MemorySearchHit(
                        "episodic", m.id().toString(), 1.0 / (i + 1), "", m.content(), m.tags(), null, m.createdAt()));
            }
        }
        List<MemorySearchHit> summaryHits = new ArrayList<>();
        if (summaryRepo != null) {
            List<EpochSummaryChunk> chunks = summaryRepo.searchChunksByText(userId, assistantId, query, topK);
            for (int i = 0; i < chunks.size(); i++) {
                EpochSummaryChunk c = chunks.get(i);
                summaryHits.add(new MemorySearchHit(
                        "summary", c.id().toString(), 1.0 / (i + 1), c.headingPath(), c.contentText(),
                        List.of(), c.epoch(), c.createdAt()));
            }
        }
        return RrfRanker.fuse(List.of(episodicHits, summaryHits), topK);
    }

    private List<MemorySearchHit> fallbackPgContext(UUID userId, UUID assistantId, String query, int topK) {
        if (contextRepo == null) {
            return List.of();
        }
        List<ContextItem> items = contextRepo.searchByText(userId, assistantId, query, topK);
        List<MemorySearchHit> hits = new ArrayList<>(items.size());
        for (int i = 0; i < items.size(); i++) {
            ContextItem item = items.get(i);
            hits.add(new MemorySearchHit(
                    "context",
                    String.valueOf(item.id()),
                    1.0 / (i + 1),
                    item.itemType().wireValue(),
                    item.searchText(),
                    List.of(),
                    item.epoch(),
                    item.createdAt()));
        }
        return hits;
    }
}
