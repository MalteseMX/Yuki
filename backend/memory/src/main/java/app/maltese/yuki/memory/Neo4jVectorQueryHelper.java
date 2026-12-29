package app.maltese.yuki.memory;

import app.maltese.yuki.domain.memory.GraphEdge;
import app.maltese.yuki.domain.memory.GraphEntity;
import app.maltese.yuki.domain.memory.GraphEpisode;
import org.neo4j.driver.Record;
import org.neo4j.driver.TransactionContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static app.maltese.yuki.memory.Neo4jMemoryMapper.mapEdge;
import static app.maltese.yuki.memory.Neo4jMemoryMapper.mapEntity;
import static app.maltese.yuki.memory.Neo4jMemoryMapper.mapEpisode;
import static app.maltese.yuki.memory.Neo4jMemorySchema.IDX_EDGE_VECTOR;
import static app.maltese.yuki.memory.Neo4jMemorySchema.IDX_ENTITY_VECTOR;
import static app.maltese.yuki.memory.Neo4jMemorySchema.IDX_EPISODE_VECTOR;

/**
 * Two-stage multi-tenant Neo4j vector recall helpers:
 * <ol>
 *   <li><b>Fast HNSW path</b>: queries the global Neo4j 5.x HNSW vector index with progressive
 *       {@code k} expansion, filtering by {@code (user_id, assistant_id)} and {@code score >= minScore}.</li>
 *   <li><b>Tenant-scoped exact cosine fallback</b>: if Stage 1 yields fewer than {@code limit} hits
 *       (e.g., when global top-256 candidates are saturated by other tenants), falls back to an
 *       {@code assistant_id}-indexed {@code vector.similarity.cosine} scan (bounded by
 *       {@link #MAX_TENANT_FALLBACK_SCAN} and dimension-checked), eliminating the multi-tenant recall cliff.</li>
 * </ol>
 */
final class Neo4jVectorQueryHelper {

    private static final Logger log = LoggerFactory.getLogger(Neo4jVectorQueryHelper.class);

    static final int MAX_HNSW_EXPANDED_K = 256;
    static final int MAX_TENANT_FALLBACK_SCAN = 5_000;

    record ScoredHit<T>(UUID id, T value, double score) {
    }

    private Neo4jVectorQueryHelper() {
    }

    static List<ScoredHit<GraphEntity>> queryVectorEntities(
            TransactionContext tx,
            String uid,
            String aid,
            double[] queryVector,
            int candidateK,
            int limit,
            double minScore) {
        Map<UUID, ScoredHit<GraphEntity>> hits = new LinkedHashMap<>();
        int[] kAttempts = { candidateK, Math.max(candidateK * 4, MAX_HNSW_EXPANDED_K) };
        for (int k : kAttempts) {
            try {
                List<Record> recs = tx.run("""
                        CALL db.index.vector.queryNodes($indexName, $k, $vec) YIELD node, score
                        WHERE node.user_id = $uid AND node.assistant_id = $aid
                          AND score >= $minScore
                        RETURN node AS e, score
                        ORDER BY score DESC
                        LIMIT $limit
                        """, Map.of(
                        "indexName", IDX_ENTITY_VECTOR,
                        "k", k,
                        "vec", queryVector,
                        "uid", uid,
                        "aid", aid,
                        "minScore", minScore,
                        "limit", limit)).list();
                for (Record r : recs) {
                    GraphEntity ge = mapEntity(r.get("e"));
                    double score = r.get("score").asDouble(0.0);
                    mergeBest(hits, ge.id(), ge, score);
                }
                if (hits.size() >= limit) {
                    return sortedTop(hits, limit);
                }
            } catch (RuntimeException ex) {
                log.debug("Neo4j HNSW entity vector query skipped: {}", ex.getMessage());
                break;
            }
        }

        // Stage 2: tenant-scoped exact cosine fallback when global HNSW is crowded out by other tenants.
        try {
            List<Record> fallbackRecs = tx.run("""
                    MATCH (e:Entity {assistant_id: $aid})
                    WHERE e.user_id = $uid
                      AND e.embedding IS NOT NULL
                      AND size(e.embedding) = size($vec)
                    WITH e ORDER BY e.updated_at DESC LIMIT $scanLimit
                    WITH e, vector.similarity.cosine(e.embedding, $vec) AS score
                    WHERE score >= $minScore
                    RETURN e, score
                    ORDER BY score DESC
                    LIMIT $limit
                    """, Map.of(
                    "aid", aid,
                    "uid", uid,
                    "vec", queryVector,
                    "scanLimit", MAX_TENANT_FALLBACK_SCAN,
                    "minScore", minScore,
                    "limit", limit)).list();
            for (Record r : fallbackRecs) {
                GraphEntity ge = mapEntity(r.get("e"));
                double score = r.get("score").asDouble(0.0);
                mergeBest(hits, ge.id(), ge, score);
            }
        } catch (RuntimeException ex) {
            log.debug("Neo4j tenant-scoped entity cosine fallback skipped: {}", ex.getMessage());
        }
        return sortedTop(hits, limit);
    }

    static List<ScoredHit<GraphEdge>> queryVectorEdges(
            TransactionContext tx,
            String uid,
            String aid,
            double[] queryVector,
            int candidateK,
            int limit,
            double minScore,
            boolean includeExpired,
            String timeFromIso,
            String timeToIso) {
        Map<UUID, ScoredHit<GraphEdge>> hits = new LinkedHashMap<>();
        int[] kAttempts = { candidateK, Math.max(candidateK * 4, MAX_HNSW_EXPANDED_K) };
        for (int k : kAttempts) {
            try {
                Map<String, Object> params = new LinkedHashMap<>();
                params.put("indexName", IDX_EDGE_VECTOR);
                params.put("k", k);
                params.put("vec", queryVector);
                params.put("uid", uid);
                params.put("aid", aid);
                params.put("minScore", minScore);
                params.put("includeExpired", includeExpired);
                params.put("timeFrom", timeFromIso);
                params.put("timeTo", timeToIso);
                params.put("limit", limit);
                List<Record> recs = tx.run("""
                        CALL db.index.vector.queryRelationships($indexName, $k, $vec) YIELD relationship AS r, score
                        WHERE r.user_id = $uid AND r.assistant_id = $aid
                          AND score >= $minScore
                          AND ($includeExpired OR (r.invalid_at IS NULL AND r.expired_at IS NULL))
                          AND ($timeFrom IS NULL OR r.valid_at >= $timeFrom)
                          AND ($timeTo IS NULL OR r.valid_at <= $timeTo)
                        WITH r, score, startNode(r) AS s, endNode(r) AS o
                        RETURN r, s.id AS srcId, s.name AS srcName, o.id AS dstId, o.name AS dstName, score
                        ORDER BY score DESC
                        LIMIT $limit
                        """, params).list();
                for (Record r : recs) {
                    GraphEdge ge = mapEdge(r);
                    double score = r.get("score").asDouble(0.0);
                    mergeBest(hits, ge.id(), ge, score);
                }
                if (hits.size() >= limit) {
                    return sortedTop(hits, limit);
                }
            } catch (RuntimeException ex) {
                log.debug("Neo4j HNSW edge vector query skipped: {}", ex.getMessage());
                break;
            }
        }

        // Stage 2: tenant-scoped exact cosine fallback anchored on yuki_edge_assistant_idx.
        try {
            Map<String, Object> fallbackParams = new LinkedHashMap<>();
            fallbackParams.put("aid", aid);
            fallbackParams.put("uid", uid);
            fallbackParams.put("vec", queryVector);
            fallbackParams.put("scanLimit", MAX_TENANT_FALLBACK_SCAN);
            fallbackParams.put("minScore", minScore);
            fallbackParams.put("includeExpired", includeExpired);
            fallbackParams.put("timeFrom", timeFromIso);
            fallbackParams.put("timeTo", timeToIso);
            fallbackParams.put("limit", limit);
            List<Record> fallbackRecs = tx.run("""
                    MATCH (s:Entity)-[r:RELATES_TO {assistant_id: $aid}]->(o:Entity)
                    WHERE r.user_id = $uid
                      AND r.embedding IS NOT NULL
                      AND size(r.embedding) = size($vec)
                      AND ($includeExpired OR (r.invalid_at IS NULL AND r.expired_at IS NULL))
                      AND ($timeFrom IS NULL OR r.valid_at >= $timeFrom)
                      AND ($timeTo IS NULL OR r.valid_at <= $timeTo)
                    WITH r, s, o ORDER BY r.created_at DESC LIMIT $scanLimit
                    WITH r, s, o, vector.similarity.cosine(r.embedding, $vec) AS score
                    WHERE score >= $minScore
                    RETURN r, s.id AS srcId, s.name AS srcName, o.id AS dstId, o.name AS dstName, score
                    ORDER BY score DESC
                    LIMIT $limit
                    """, fallbackParams).list();
            for (Record r : fallbackRecs) {
                GraphEdge ge = mapEdge(r);
                double score = r.get("score").asDouble(0.0);
                mergeBest(hits, ge.id(), ge, score);
            }
        } catch (RuntimeException ex) {
            log.debug("Neo4j tenant-scoped edge cosine fallback skipped: {}", ex.getMessage());
        }
        return sortedTop(hits, limit);
    }

    static List<ScoredHit<GraphEpisode>> queryVectorEpisodes(
            TransactionContext tx,
            String uid,
            String aid,
            double[] queryVector,
            int candidateK,
            int limit,
            double minScore,
            String timeFromIso,
            String timeToIso) {
        Map<UUID, ScoredHit<GraphEpisode>> hits = new LinkedHashMap<>();
        int[] kAttempts = { candidateK, Math.max(candidateK * 4, MAX_HNSW_EXPANDED_K) };
        for (int k : kAttempts) {
            try {
                Map<String, Object> params = new LinkedHashMap<>();
                params.put("indexName", IDX_EPISODE_VECTOR);
                params.put("k", k);
                params.put("vec", queryVector);
                params.put("uid", uid);
                params.put("aid", aid);
                params.put("minScore", minScore);
                params.put("timeFrom", timeFromIso);
                params.put("timeTo", timeToIso);
                params.put("limit", limit);
                List<Record> recs = tx.run("""
                        CALL db.index.vector.queryNodes($indexName, $k, $vec) YIELD node AS ep, score
                        WHERE ep.user_id = $uid AND ep.assistant_id = $aid
                          AND score >= $minScore
                          AND ($timeFrom IS NULL OR ep.ended_at >= $timeFrom)
                          AND ($timeTo IS NULL OR ep.started_at <= $timeTo)
                        OPTIONAL MATCH (ep)-[:MENTIONS]->(me:Entity)
                        RETURN ep, collect(DISTINCT me.name) AS mentioned, score
                        ORDER BY score DESC
                        LIMIT $limit
                        """, params).list();
                for (Record r : recs) {
                    GraphEpisode ep = mapEpisode(r);
                    double score = r.get("score").asDouble(0.0);
                    mergeBest(hits, ep.id(), ep, score);
                }
                if (hits.size() >= limit) {
                    return sortedTop(hits, limit);
                }
            } catch (RuntimeException ex) {
                log.debug("Neo4j HNSW episode vector query skipped: {}", ex.getMessage());
                break;
            }
        }

        // Stage 2: tenant-scoped exact cosine fallback anchored on yuki_episode_assistant_ended_idx.
        try {
            Map<String, Object> fallbackParams = new LinkedHashMap<>();
            fallbackParams.put("aid", aid);
            fallbackParams.put("uid", uid);
            fallbackParams.put("vec", queryVector);
            fallbackParams.put("scanLimit", MAX_TENANT_FALLBACK_SCAN);
            fallbackParams.put("minScore", minScore);
            fallbackParams.put("timeFrom", timeFromIso);
            fallbackParams.put("timeTo", timeToIso);
            fallbackParams.put("limit", limit);
            List<Record> fallbackRecs = tx.run("""
                    MATCH (ep:Episode {assistant_id: $aid})
                    WHERE ep.user_id = $uid
                      AND ep.embedding IS NOT NULL
                      AND size(ep.embedding) = size($vec)
                      AND ($timeFrom IS NULL OR ep.ended_at >= $timeFrom)
                      AND ($timeTo IS NULL OR ep.started_at <= $timeTo)
                    WITH ep ORDER BY ep.ended_at DESC LIMIT $scanLimit
                    WITH ep, vector.similarity.cosine(ep.embedding, $vec) AS score
                    WHERE score >= $minScore
                    OPTIONAL MATCH (ep)-[:MENTIONS]->(me:Entity)
                    RETURN ep, collect(DISTINCT me.name) AS mentioned, score
                    ORDER BY score DESC
                    LIMIT $limit
                    """, fallbackParams).list();
            for (Record r : fallbackRecs) {
                GraphEpisode ep = mapEpisode(r);
                double score = r.get("score").asDouble(0.0);
                mergeBest(hits, ep.id(), ep, score);
            }
        } catch (RuntimeException ex) {
            log.debug("Neo4j tenant-scoped episode cosine fallback skipped: {}", ex.getMessage());
        }
        return sortedTop(hits, limit);
    }

    private static <T> void mergeBest(Map<UUID, ScoredHit<T>> hits, UUID id, T value, double score) {
        ScoredHit<T> prev = hits.get(id);
        if (prev == null || score > prev.score()) {
            hits.put(id, new ScoredHit<>(id, value, score));
        }
    }

    private static <T> List<ScoredHit<T>> sortedTop(Map<UUID, ScoredHit<T>> hits, int limit) {
        if (hits.isEmpty()) {
            return List.of();
        }
        List<ScoredHit<T>> sorted = new ArrayList<>(hits.values());
        sorted.sort(Comparator.comparingDouble(ScoredHit<T>::score).reversed());
        return sorted.size() <= limit ? List.copyOf(sorted) : List.copyOf(sorted.subList(0, limit));
    }
}
