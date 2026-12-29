package app.maltese.yuki.memory;

import app.maltese.yuki.common.id.UuidV7;
import app.maltese.yuki.domain.memory.GraphEntity;
import app.maltese.yuki.domain.memory.GraphEntityMergeSpec;
import org.neo4j.driver.Record;
import org.neo4j.driver.TransactionContext;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static app.maltese.yuki.memory.Neo4jMemoryMapper.mapEntity;
import static app.maltese.yuki.memory.Neo4jMemoryMapper.mergeDistinct;
import static app.maltese.yuki.memory.Neo4jMemoryMapper.normalizeName;

/**
 * Handles entity upsert-merge and duplicate entity consolidation in Neo4j.
 */
final class Neo4jEntityMerger {

    record MergeOutcome(int mergedCount, GraphEntity updatedKeep) {
        static final MergeOutcome EMPTY = new MergeOutcome(0, null);
    }

    private Neo4jEntityMerger() {
    }

    static GraphEntity mergeEntity(
            TransactionContext tx,
            String uid,
            String aid,
            String name,
            String entityType,
            List<String> aliases,
            List<String> identifiers,
            String summary,
            double[] embedding,
            String nowIso) {
        return mergeEntity(tx, uid, aid, name, entityType, aliases, identifiers, summary, embedding, true, nowIso);
    }

    static GraphEntity mergeEntity(
            TransactionContext tx,
            String uid,
            String aid,
            String name,
            String entityType,
            List<String> aliases,
            List<String> identifiers,
            String summary,
            double[] embedding,
            boolean overwriteExistingEmbedding,
            String nowIso) {
        String normalized = normalizeName(name);
        UUID newId = UuidV7.next();

        Optional<Record> existing = tx.run("""
                MATCH (e:Entity {assistant_id: $aid, normalized_name: $norm})
                WHERE e.user_id = $uid
                RETURN e
                """, Map.of("aid", aid, "norm", normalized, "uid", uid)).list().stream().findFirst();

        List<String> mergedAliases = aliases == null ? List.of() : aliases;
        List<String> mergedIdentifiers = identifiers == null ? List.of() : identifiers;
        String resolvedSummary = summary == null ? "" : summary;
        String resolvedType = (entityType == null || entityType.isBlank()) ? "concept" : entityType;

        if (existing.isPresent()) {
            GraphEntity cur = mapEntity(existing.get().get("e"));
            mergedAliases = mergeDistinct(cur.aliases(), mergedAliases);
            mergedIdentifiers = mergeDistinct(cur.identifiers(), mergedIdentifiers);
            if (resolvedSummary.isBlank()) {
                resolvedSummary = cur.summary();
            }
            if ("concept".equals(resolvedType) && !cur.entityType().isBlank()) {
                resolvedType = cur.entityType();
            }
        }

        Map<String, Object> params = new LinkedHashMap<>();
        params.put("id", newId.toString());
        params.put("uid", uid);
        params.put("aid", aid);
        params.put("name", name.trim());
        params.put("norm", normalized);
        params.put("entityType", resolvedType);
        params.put("aliases", mergedAliases);
        params.put("identifiers", mergedIdentifiers);
        params.put("summary", resolvedSummary);
        params.put("now", nowIso);
        params.put("embedding", embedding);
        params.put("overwriteEmbedding", overwriteExistingEmbedding);

        Record rec = tx.run("""
                MERGE (e:Entity {assistant_id: $aid, normalized_name: $norm})
                ON CREATE SET
                  e.id = $id,
                  e.user_id = $uid,
                  e.name = $name,
                  e.entity_type = $entityType,
                  e.aliases = $aliases,
                  e.identifiers = $identifiers,
                  e.summary = $summary,
                  e.created_at = $now,
                  e.updated_at = $now
                ON MATCH SET
                  e.entity_type = $entityType,
                  e.aliases = $aliases,
                  e.identifiers = $identifiers,
                  e.summary = $summary,
                  e.updated_at = $now
                FOREACH (_ IN CASE WHEN $embedding IS NOT NULL AND (e.embedding IS NULL OR $overwriteEmbedding) THEN [1] ELSE [] END |
                  SET e.embedding = $embedding
                )
                RETURN e
                """, params).single();
        return mapEntity(rec.get("e"));
    }

    static MergeOutcome executeEntityMerge(
            TransactionContext tx,
            String uid,
            String aid,
            GraphEntityMergeSpec spec,
            String nowIso) {
        String keepNorm = normalizeName(spec.keep());
        List<Record> keepRecs = tx.run("""
                MATCH (k:Entity {user_id: $uid, assistant_id: $aid})
                WHERE k.normalized_name = $norm OR any(a IN coalesce(k.aliases, []) WHERE toLower(a) = $norm)
                RETURN k LIMIT 1
                """, Map.of("uid", uid, "aid", aid, "norm", keepNorm)).list();
        if (keepRecs.isEmpty()) {
            return MergeOutcome.EMPTY;
        }
        GraphEntity keep = mapEntity(keepRecs.get(0).get("k"));

        List<String> aliases = new ArrayList<>(keep.aliases());
        List<String> identifiers = new ArrayList<>(keep.identifiers());
        String summary = keep.summary();

        int mergedCount = 0;
        for (String targetName : spec.merge()) {
            String targetNorm = normalizeName(targetName);
            List<Record> dupRecs = tx.run("""
                    MATCH (d:Entity {user_id: $uid, assistant_id: $aid})
                    WHERE (d.normalized_name = $norm OR any(a IN coalesce(d.aliases, []) WHERE toLower(a) = $norm))
                      AND d.id <> $keepId
                    RETURN d
                    """, Map.of("uid", uid, "aid", aid, "norm", targetNorm, "keepId", keep.id().toString())).list();

            for (Record dupRec : dupRecs) {
                GraphEntity dup = mapEntity(dupRec.get("d"));
                aliases = mergeDistinct(aliases, List.of(dup.name()));
                aliases = mergeDistinct(aliases, dup.aliases());
                identifiers = mergeDistinct(identifiers, dup.identifiers());
                if (summary.isBlank() && !dup.summary().isBlank()) {
                    summary = dup.summary();
                }

                // Migrate outgoing edges without duplicating identical active facts already on keep.
                tx.run("""
                        MATCH (d:Entity {id: $dupId, user_id: $uid, assistant_id: $aid})-[r:RELATES_TO]->(dst:Entity)
                        WHERE dst.id <> $keepId
                        MATCH (k:Entity {id: $keepId, user_id: $uid, assistant_id: $aid})
                        WHERE NOT EXISTS {
                          MATCH (k)-[ex:RELATES_TO]->(dst)
                          WHERE ex.user_id = $uid AND ex.assistant_id = $aid
                            AND ex.invalid_at IS NULL AND r.invalid_at IS NULL
                            AND toLower(ex.predicate) = toLower(r.predicate)
                            AND toLower(ex.fact) = toLower(r.fact)
                        }
                        CREATE (k)-[nr:RELATES_TO]->(dst)
                        SET nr = properties(r)
                        """, Map.of("dupId", dup.id().toString(), "keepId", keep.id().toString(), "uid", uid, "aid", aid))
                        .consume();

                // Migrate incoming edges without duplicating identical active facts already on keep.
                tx.run("""
                        MATCH (src:Entity)-[r:RELATES_TO]->(d:Entity {id: $dupId, user_id: $uid, assistant_id: $aid})
                        WHERE src.id <> $keepId
                        MATCH (k:Entity {id: $keepId, user_id: $uid, assistant_id: $aid})
                        WHERE NOT EXISTS {
                          MATCH (src)-[ex:RELATES_TO]->(k)
                          WHERE ex.user_id = $uid AND ex.assistant_id = $aid
                            AND ex.invalid_at IS NULL AND r.invalid_at IS NULL
                            AND toLower(ex.predicate) = toLower(r.predicate)
                            AND toLower(ex.fact) = toLower(r.fact)
                        }
                        CREATE (src)-[nr:RELATES_TO]->(k)
                        SET nr = properties(r)
                        """, Map.of("dupId", dup.id().toString(), "keepId", keep.id().toString(), "uid", uid, "aid", aid))
                        .consume();

                tx.run("""
                        MATCH (ep:Episode)-[m:MENTIONS]->(d:Entity {id: $dupId, user_id: $uid, assistant_id: $aid})
                        MATCH (k:Entity {id: $keepId, user_id: $uid, assistant_id: $aid})
                        MERGE (ep)-[:MENTIONS]->(k)
                        """, Map.of("dupId", dup.id().toString(), "keepId", keep.id().toString(), "uid", uid, "aid", aid))
                        .consume();

                tx.run("""
                        MATCH (d:Entity {id: $dupId, user_id: $uid, assistant_id: $aid})
                        DETACH DELETE d
                        """, Map.of("dupId", dup.id().toString(), "uid", uid, "aid", aid)).consume();
                mergedCount++;
            }
        }

        if (mergedCount > 0) {
            Record updatedRec = tx.run("""
                    MATCH (k:Entity {id: $keepId, user_id: $uid, assistant_id: $aid})
                    SET k.aliases = $aliases,
                        k.identifiers = $identifiers,
                        k.summary = $summary,
                        k.updated_at = $now
                    RETURN k
                    """, Map.of(
                    "keepId", keep.id().toString(),
                    "uid", uid,
                    "aid", aid,
                    "aliases", aliases,
                    "identifiers", identifiers,
                    "summary", summary,
                    "now", nowIso)).single();
            return new MergeOutcome(mergedCount, mapEntity(updatedRec.get("k")));
        }
        return MergeOutcome.EMPTY;
    }
}
