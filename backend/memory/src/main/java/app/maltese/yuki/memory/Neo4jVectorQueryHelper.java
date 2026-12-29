package app.maltese.yuki.memory;

import app.maltese.yuki.domain.memory.GraphEdge;
import app.maltese.yuki.domain.memory.GraphEntity;
import app.maltese.yuki.domain.memory.GraphEpisode;
import org.neo4j.driver.Record;
import org.neo4j.driver.TransactionContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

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
 * Multi-tenant Neo4j HNSW vector recall helpers with expanded-k retry to prevent
 * under-fetching when global vector candidates belong to other tenants.
 */
final class Neo4jVectorQueryHelper {

    private static final Logger log = LoggerFactory.getLogger(Neo4jVectorQueryHelper.class);

    private Neo4jVectorQueryHelper() {
    }

    static void queryVectorEntities(
            TransactionContext tx,
            String uid,
            String aid,
            double[] queryVector,
            int candidateK,
            int limit,
            Map<UUID, GraphEntity> out) {
        int[] kAttempts = { candidateK, Math.max(candidateK * 4, 250) };
        for (int k : kAttempts) {
            try {
                List<Record> recs = tx.run("""
                        CALL db.index.vector.queryNodes($indexName, $k, $vec) YIELD node, score
                        WHERE node.user_id = $uid AND node.assistant_id = $aid
                        RETURN node AS e, score
                        ORDER BY score DESC
                        LIMIT $limit
                        """, Map.of(
                        "indexName", IDX_ENTITY_VECTOR,
                        "k", k,
                        "vec", queryVector,
                        "uid", uid,
                        "aid", aid,
                        "limit", limit)).list();
                for (Record r : recs) {
                    GraphEntity ge = mapEntity(r.get("e"));
                    out.putIfAbsent(ge.id(), ge);
                }
                if (recs.size() >= limit) {
                    return;
                }
            } catch (RuntimeException ex) {
                log.debug("Neo4j entity vector query skipped: {}", ex.getMessage());
                return;
            }
        }
    }

    static void queryVectorEdges(
            TransactionContext tx,
            String uid,
            String aid,
            double[] queryVector,
            int candidateK,
            int limit,
            boolean includeExpired,
            String timeFromIso,
            String timeToIso,
            Map<UUID, GraphEdge> out) {
        int[] kAttempts = { candidateK, Math.max(candidateK * 4, 250) };
        for (int k : kAttempts) {
            try {
                Map<String, Object> params = new LinkedHashMap<>();
                params.put("indexName", IDX_EDGE_VECTOR);
                params.put("k", k);
                params.put("vec", queryVector);
                params.put("uid", uid);
                params.put("aid", aid);
                params.put("includeExpired", includeExpired);
                params.put("timeFrom", timeFromIso);
                params.put("timeTo", timeToIso);
                params.put("limit", limit);
                List<Record> recs = tx.run("""
                        CALL db.index.vector.queryRelationships($indexName, $k, $vec) YIELD relationship AS r, score
                        WHERE r.user_id = $uid AND r.assistant_id = $aid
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
                    out.putIfAbsent(ge.id(), ge);
                }
                if (recs.size() >= limit) {
                    return;
                }
            } catch (RuntimeException ex) {
                log.debug("Neo4j edge vector query skipped: {}", ex.getMessage());
                return;
            }
        }
    }

    static void queryVectorEpisodes(
            TransactionContext tx,
            String uid,
            String aid,
            double[] queryVector,
            int candidateK,
            int limit,
            String timeFromIso,
            String timeToIso,
            Map<UUID, GraphEpisode> out) {
        int[] kAttempts = { candidateK, Math.max(candidateK * 4, 250) };
        for (int k : kAttempts) {
            try {
                Map<String, Object> params = new LinkedHashMap<>();
                params.put("indexName", IDX_EPISODE_VECTOR);
                params.put("k", k);
                params.put("vec", queryVector);
                params.put("uid", uid);
                params.put("aid", aid);
                params.put("timeFrom", timeFromIso);
                params.put("timeTo", timeToIso);
                params.put("limit", limit);
                List<Record> recs = tx.run("""
                        CALL db.index.vector.queryNodes($indexName, $k, $vec) YIELD node AS ep, score
                        WHERE ep.user_id = $uid AND ep.assistant_id = $aid
                          AND ($timeFrom IS NULL OR ep.ended_at >= $timeFrom)
                          AND ($timeTo IS NULL OR ep.started_at <= $timeTo)
                        OPTIONAL MATCH (ep)-[:MENTIONS]->(me:Entity)
                        RETURN ep, collect(DISTINCT me.name) AS mentioned, score
                        ORDER BY score DESC
                        LIMIT $limit
                        """, params).list();
                for (Record r : recs) {
                    GraphEpisode ep = mapEpisode(r);
                    out.putIfAbsent(ep.id(), ep);
                }
                if (recs.size() >= limit) {
                    return;
                }
            } catch (RuntimeException ex) {
                log.debug("Neo4j episode vector query skipped: {}", ex.getMessage());
                return;
            }
        }
    }
}
