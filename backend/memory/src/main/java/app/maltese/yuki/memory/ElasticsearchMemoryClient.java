package app.maltese.yuki.memory;

import app.maltese.yuki.domain.memory.EpisodicMemory;
import app.maltese.yuki.domain.memory.EpochSummaryChunk;
import app.maltese.yuki.domain.memory.MemorySearchHit;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.query_dsl.Query;
import co.elastic.clients.elasticsearch.core.BulkRequest;
import co.elastic.clients.elasticsearch.core.BulkResponse;
import co.elastic.clients.elasticsearch.core.SearchResponse;
import co.elastic.clients.elasticsearch.core.search.Hit;
import co.elastic.clients.json.jackson.JacksonJsonpMapper;
import co.elastic.clients.transport.rest_client.RestClientTransport;
import org.apache.http.Header;
import org.apache.http.HttpHost;
import org.apache.http.message.BasicHeader;
import org.elasticsearch.client.RestClient;
import org.elasticsearch.client.RestClientBuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Official Elasticsearch 8 Java Client ({@code co.elastic.clients:elasticsearch-java}) adapter
 * for per-assistant memory indices ({@code yuki_episodic}, {@code yuki_summary}, {@code yuki_context}).
 *
 * <p>Every write and query enforces both shard {@code routing = assistantId} and strict
 * {@code term(user_id)} + {@code term(assistant_id)} filters.
 */
public class ElasticsearchMemoryClient implements AutoCloseable {

    public static final String ALIAS_EPISODIC = "yuki_episodic";
    public static final String ALIAS_SUMMARY = "yuki_summary";
    public static final String ALIAS_CONTEXT = "yuki_context";

    private static final Logger log = LoggerFactory.getLogger(ElasticsearchMemoryClient.class);

    private final RestClient restClient;
    private final RestClientTransport transport;
    private final ElasticsearchClient client;

    public ElasticsearchMemoryClient(String esUrl, String username, String password) {
        DomainPreconditions.requireNonBlank(esUrl, "esUrl");
        RestClientBuilder builder = RestClient.builder(HttpHost.create(esUrl.trim()));
        if (username != null && !username.isBlank()) {
            String raw = username + ":" + (password == null ? "" : password);
            String encoded = Base64.getEncoder().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
            builder.setDefaultHeaders(new Header[]{new BasicHeader("Authorization", "Basic " + encoded)});
        }
        this.restClient = builder.build();
        this.transport = new RestClientTransport(restClient, new JacksonJsonpMapper());
        this.client = new ElasticsearchClient(transport);
    }

    public ElasticsearchMemoryClient(ElasticsearchClient client) {
        this.restClient = null;
        this.transport = null;
        this.client = DomainPreconditions.requireNonNull(client, "client");
    }

    public void upsertEpisodic(EpisodicMemory memory, float[] embedding) throws IOException {
        DomainPreconditions.requireNonNull(memory, "memory");
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("memory_id", memory.id().toString());
        doc.put("user_id", memory.userId().toString());
        doc.put("assistant_id", memory.assistantId().toString());
        doc.put("content", memory.content());
        doc.put("tags", memory.tags());
        doc.put("importance", memory.importance());
        doc.put("is_active", memory.isActive());
        if (memory.supersedesId() != null) {
            doc.put("supersedes_id", memory.supersedesId().toString());
        }
        doc.put("created_at", memory.createdAt().toString());
        doc.put("updated_at", memory.updatedAt().toString());
        if (embedding != null && embedding.length > 0) {
            doc.put("embedding", toFloatList(embedding));
        }

        BulkRequest.Builder bulk = new BulkRequest.Builder();
        bulk.operations(op -> op.index(idx -> idx
                .index(ALIAS_EPISODIC)
                .id(memory.id().toString())
                .routing(memory.assistantId().toString())
                .document(doc)));
        executeBulk(bulk.build());
    }

    public void upsertSummaryChunks(List<EpochSummaryChunk> chunks, List<float[]> embeddings) throws IOException {
        if (chunks == null || chunks.isEmpty()) {
            return;
        }
        BulkRequest.Builder bulk = new BulkRequest.Builder();
        for (int i = 0; i < chunks.size(); i++) {
            EpochSummaryChunk c = chunks.get(i);
            float[] vec = (embeddings != null && i < embeddings.size()) ? embeddings.get(i) : null;
            Map<String, Object> doc = new LinkedHashMap<>();
            doc.put("chunk_id", c.id().toString());
            doc.put("summary_id", c.summaryId().toString());
            doc.put("user_id", c.userId().toString());
            doc.put("assistant_id", c.assistantId().toString());
            doc.put("epoch", c.epoch());
            doc.put("chunk_index", c.chunkIndex());
            doc.put("heading_path", c.headingPath());
            doc.put("content", c.contentText());
            doc.put("lang", c.lang());
            doc.put("created_at", c.createdAt().toString());
            if (vec != null && vec.length > 0) {
                doc.put("embedding", toFloatList(vec));
            }
            bulk.operations(op -> op.index(idx -> idx
                    .index(ALIAS_SUMMARY)
                    .id(c.id().toString())
                    .routing(c.assistantId().toString())
                    .document(doc)));
        }
        executeBulk(bulk.build());
    }

    public void deleteDocument(String alias, UUID assistantId, String docId) throws IOException {
        BulkRequest req = new BulkRequest.Builder()
                .operations(op -> op.delete(del -> del
                        .index(alias)
                        .id(docId)
                        .routing(assistantId.toString())))
                .build();
        executeBulk(req);
    }

    @SuppressWarnings("unchecked")
    public List<MemorySearchHit> searchBm25(
            String alias,
            String sourceTag,
            UUID userId,
            UUID assistantId,
            String queryText,
            boolean activeOnly,
            int topK) throws IOException {
        List<Query> filters = baseFilters(userId, assistantId, activeOnly);
        SearchResponse<Map> resp = client.search(s -> s
                        .index(alias)
                        .routing(assistantId.toString())
                        .size(topK)
                        .query(q -> q.bool(b -> b
                                .filter(filters)
                                .must(m -> m.multiMatch(mm -> mm
                                        .query(queryText)
                                        .fields("content^2", "content.code", "tags^1.5", "heading_path^1.5"))))),
                Map.class);
        return extractHits(resp, sourceTag);
    }

    @SuppressWarnings("unchecked")
    public List<MemorySearchHit> searchKnn(
            String alias,
            String sourceTag,
            UUID userId,
            UUID assistantId,
            float[] queryVector,
            boolean activeOnly,
            int topK) throws IOException {
        if (queryVector == null || queryVector.length == 0) {
            return List.of();
        }
        List<Query> filters = baseFilters(userId, assistantId, activeOnly);
        List<Float> vectorList = toFloatList(queryVector);
        int candidates = Math.max(topK * 4, 40);

        SearchResponse<Map> resp = client.search(s -> s
                        .index(alias)
                        .routing(assistantId.toString())
                        .size(topK)
                        .knn(k -> k
                                .field("embedding")
                                .queryVector(vectorList)
                                .k(topK)
                                .numCandidates(candidates)
                                .filter(filters)),
                Map.class);
        return extractHits(resp, sourceTag);
    }

    private void executeBulk(BulkRequest req) throws IOException {
        BulkResponse resp = client.bulk(req);
        if (resp.errors()) {
            log.warn("Elasticsearch bulk operation reported partial errors");
        }
    }

    private static List<Query> baseFilters(UUID userId, UUID assistantId, boolean activeOnly) {
        List<Query> filters = new ArrayList<>();
        filters.add(Query.of(q -> q.term(t -> t.field("user_id").value(userId.toString()))));
        filters.add(Query.of(q -> q.term(t -> t.field("assistant_id").value(assistantId.toString()))));
        if (activeOnly) {
            filters.add(Query.of(q -> q.term(t -> t.field("is_active").value(true))));
        }
        return filters;
    }

    @SuppressWarnings("unchecked")
    private static List<MemorySearchHit> extractHits(SearchResponse<Map> resp, String sourceTag) {
        List<MemorySearchHit> out = new ArrayList<>();
        for (Hit<Map> hit : resp.hits().hits()) {
            Map<String, Object> src = hit.source();
            if (src == null) {
                continue;
            }
            String id = hit.id() != null ? hit.id() : String.valueOf(src.getOrDefault("memory_id", ""));
            double score = hit.score() == null ? 0.0 : hit.score();
            String title = stringVal(src.get("heading_path"));
            String content = stringVal(src.get("content"));
            List<String> tags = listStrings(src.get("tags"));
            Integer epoch = intVal(src.get("epoch"));
            Instant createdAt = parseInstant(src.get("created_at"));
            out.add(new MemorySearchHit(sourceTag, id, score, title, content, tags, epoch, createdAt));
        }
        return out;
    }

    private static List<Float> toFloatList(float[] arr) {
        List<Float> list = new ArrayList<>(arr.length);
        for (float v : arr) {
            list.add(v);
        }
        return list;
    }

    private static String stringVal(Object v) {
        return v == null ? "" : String.valueOf(v);
    }

    private static List<String> listStrings(Object v) {
        if (v instanceof List<?> list) {
            List<String> res = new ArrayList<>(list.size());
            for (Object item : list) {
                if (item != null) {
                    res.add(String.valueOf(item));
                }
            }
            return res;
        }
        return List.of();
    }

    private static Integer intVal(Object v) {
        if (v instanceof Number n) {
            return n.intValue();
        }
        return null;
    }

    private static Instant parseInstant(Object v) {
        if (v == null) {
            return null;
        }
        try {
            return Instant.parse(String.valueOf(v));
        } catch (RuntimeException ex) {
            return null;
        }
    }

    @Override
    public void close() throws IOException {
        if (transport != null) {
            transport.close();
        }
        if (restClient != null) {
            restClient.close();
        }
    }
}
