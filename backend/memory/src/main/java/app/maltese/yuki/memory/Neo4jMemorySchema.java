package app.maltese.yuki.memory;

import org.neo4j.driver.Session;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

/**
 * DDL bootstrapper for Neo4j 5.x constraints, range indexes, and HNSW vector indexes.
 */
final class Neo4jMemorySchema {

    private static final Logger log = LoggerFactory.getLogger(Neo4jMemorySchema.class);

    static final String IDX_ENTITY_VECTOR = "yuki_entity_embedding_idx";
    static final String IDX_EDGE_VECTOR = "yuki_edge_embedding_idx";
    static final String IDX_EPISODE_VECTOR = "yuki_episode_embedding_idx";

    private static final List<String> CORE_DDL = List.of(
            "CREATE CONSTRAINT yuki_entity_assistant_norm_uniq IF NOT EXISTS "
                    + "FOR (e:Entity) REQUIRE (e.assistant_id, e.normalized_name) IS UNIQUE",
            "CREATE INDEX yuki_entity_assistant_id_idx IF NOT EXISTS "
                    + "FOR (e:Entity) ON (e.assistant_id, e.id)",
            "CREATE INDEX yuki_edge_assistant_idx IF NOT EXISTS "
                    + "FOR ()-[r:RELATES_TO]-() ON (r.assistant_id)",
            "CREATE INDEX yuki_episode_assistant_ended_idx IF NOT EXISTS "
                    + "FOR (ep:Episode) ON (ep.assistant_id, ep.ended_at)",
            "CREATE INDEX yuki_episode_assistant_id_idx IF NOT EXISTS "
                    + "FOR (ep:Episode) ON (ep.assistant_id, ep.id)");

    private Neo4jMemorySchema() {
    }

    static void ensure(Session session, int embeddingDimensions) {
        for (String stmt : CORE_DDL) {
            session.run(stmt).consume();
        }
        if (embeddingDimensions > 0) {
            createVectorIndexBestEffort(session,
                    "CREATE VECTOR INDEX " + IDX_ENTITY_VECTOR + " IF NOT EXISTS "
                            + "FOR (e:Entity) ON (e.embedding) "
                            + "OPTIONS {indexConfig: {`vector.dimensions`: " + embeddingDimensions
                            + ", `vector.similarity_function`: 'cosine'}}");
            createVectorIndexBestEffort(session,
                    "CREATE VECTOR INDEX " + IDX_EDGE_VECTOR + " IF NOT EXISTS "
                            + "FOR ()-[r:RELATES_TO]-() ON (r.embedding) "
                            + "OPTIONS {indexConfig: {`vector.dimensions`: " + embeddingDimensions
                            + ", `vector.similarity_function`: 'cosine'}}");
            createVectorIndexBestEffort(session,
                    "CREATE VECTOR INDEX " + IDX_EPISODE_VECTOR + " IF NOT EXISTS "
                            + "FOR (ep:Episode) ON (ep.embedding) "
                            + "OPTIONS {indexConfig: {`vector.dimensions`: " + embeddingDimensions
                            + ", `vector.similarity_function`: 'cosine'}}");
        }
    }

    private static void createVectorIndexBestEffort(Session session, String cypher) {
        try {
            session.run(cypher).consume();
        } catch (RuntimeException ex) {
            log.warn("Could not ensure Neo4j vector index (continuing with exact/alias search): {}", ex.getMessage());
        }
    }
}
