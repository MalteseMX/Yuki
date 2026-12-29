package app.maltese.yuki.memory;

import app.maltese.yuki.common.id.UuidV7;
import app.maltese.yuki.domain.memory.EmbeddingPort;
import app.maltese.yuki.domain.memory.GraphEdge;
import app.maltese.yuki.domain.memory.GraphEntity;
import app.maltese.yuki.domain.memory.GraphEntityMergeSpec;
import app.maltese.yuki.domain.memory.GraphEpisode;
import app.maltese.yuki.domain.memory.GraphEpisodeRecordRequest;
import app.maltese.yuki.domain.memory.GraphFactUpsert;
import app.maltese.yuki.domain.memory.GraphInvalidateRequest;
import app.maltese.yuki.domain.memory.GraphInvalidateResult;
import app.maltese.yuki.domain.memory.GraphSearchRequest;
import app.maltese.yuki.domain.memory.GraphSearchResult;
import app.maltese.yuki.domain.memory.GraphTripleMatcher;
import app.maltese.yuki.domain.memory.GraphUpsertResult;
import app.maltese.yuki.domain.memory.MemoryGraphPort;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import org.neo4j.driver.AuthTokens;
import org.neo4j.driver.Driver;
import org.neo4j.driver.GraphDatabase;
import org.neo4j.driver.Record;
import org.neo4j.driver.Session;
import org.neo4j.driver.SessionConfig;
import org.neo4j.driver.TransactionContext;
import org.neo4j.driver.Value;
import org.neo4j.driver.Values;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Neo4j 5.x implementation of {@link MemoryGraphPort}.
 *
 * <p>Stores per-assistant {@code :Entity} nodes, bitemporal {@code :RELATES_TO} fact edges
 * carrying PostgreSQL {@code context_items} anchors, and sequential timeline {@code :Episode}
 * milestones ({@code :NEXT} / {@code :MENTIONS}). Uses native Neo4j HNSW vector indexes +
 * exact/alias/identifier lookup + 1..3 hop traversal with zero dictionary tokenizers.
 */
public final class Neo4jMemoryGraphRepository implements MemoryGraphPort, AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(Neo4jMemoryGraphRepository.class);

    // Fixed-width UTC ISO-8601 (always includes 3-digit millis) so lexicographical range
    // comparisons in Cypher match chronological Instant order even on whole-second timestamps.
    private static final DateTimeFormatter ISO_UTC_MILLIS =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);

    static final String IDX_ENTITY_VECTOR = "yuki_entity_embedding_idx";
    static final String IDX_EDGE_VECTOR = "yuki_edge_embedding_idx";
    static final String IDX_EPISODE_VECTOR = "yuki_episode_embedding_idx";

    private final Driver driver;
    private final boolean ownsDriver;
    private final String database;
    private final EmbeddingPort embeddingPort;
    private final int embeddingDimensions;
    private final Clock clock;
    private final AtomicBoolean schemaEnsured = new AtomicBoolean(false);

    public Neo4jMemoryGraphRepository(
            String uri,
            String username,
            String password,
            String database,
            EmbeddingPort embeddingPort,
            int embeddingDimensions,
            Clock clock) {
        this(
                GraphDatabase.driver(
                        DomainPreconditions.requireNonBlank(uri, "neo4j uri"),
                        (username == null || username.isBlank())
                                ? AuthTokens.none()
                                : AuthTokens.basic(username, password == null ? "" : password)),
                true,
                database,
                embeddingPort,
                embeddingDimensions,
                clock);
    }

    public Neo4jMemoryGraphRepository(
            Driver driver,
            String database,
            EmbeddingPort embeddingPort,
            int embeddingDimensions,
            Clock clock) {
        this(driver, false, database, embeddingPort, embeddingDimensions, clock);
    }

    private Neo4jMemoryGraphRepository(
            Driver driver,
            boolean ownsDriver,
            String database,
            EmbeddingPort embeddingPort,
            int embeddingDimensions,
            Clock clock) {
        this.driver = DomainPreconditions.requireNonNull(driver, "driver");
        this.ownsDriver = ownsDriver;
        this.database = (database == null || database.isBlank()) ? "neo4j" : database.trim();
        this.embeddingPort = embeddingPort == null ? EmbeddingPort.noop() : embeddingPort;
        this.embeddingDimensions = Math.max(0, Math.min(8192, embeddingDimensions));
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    /**
     * Ensures Neo4j constraints, range indexes, and native HNSW vector indexes exist.
     */
    public void ensureSchema() {
        if (schemaEnsured.get()) {
            return;
        }
        synchronized (schemaEnsured) {
            if (schemaEnsured.get()) {
                return;
            }
            try (Session session = openSession()) {
                List<String> ddl = new ArrayList<>();
                ddl.add("CREATE CONSTRAINT yuki_entity_assistant_norm_uniq IF NOT EXISTS "
                        + "FOR (e:Entity) REQUIRE (e.assistant_id, e.normalized_name) IS UNIQUE");
                ddl.add("CREATE INDEX yuki_entity_assistant_id_idx IF NOT EXISTS "
                        + "FOR (e:Entity) ON (e.assistant_id, e.id)");
                ddl.add("CREATE INDEX yuki_episode_assistant_ended_idx IF NOT EXISTS "
                        + "FOR (ep:Episode) ON (ep.assistant_id, ep.ended_at)");
                ddl.add("CREATE INDEX yuki_episode_assistant_id_idx IF NOT EXISTS "
                        + "FOR (ep:Episode) ON (ep.assistant_id, ep.id)");

                for (String stmt : ddl) {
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
                schemaEnsured.set(true);
            }
        }
    }

    private void createVectorIndexBestEffort(Session session, String cypher) {
        try {
            session.run(cypher).consume();
        } catch (RuntimeException ex) {
            log.warn("Could not ensure Neo4j vector index (continuing with exact/alias search): {}", ex.getMessage());
        }
    }

    @Override
    public GraphUpsertResult upsertFacts(
            UUID userId,
            UUID assistantId,
            List<GraphFactUpsert> facts,
            UUID sourceRunId,
            Integer sourceEpoch,
            Long sourceItemId) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        if (facts == null || facts.isEmpty()) {
            return GraphUpsertResult.empty();
        }
        ensureSchema();

        Instant now = clock.instant();
        String userIdStr = userId.toString();
        String assistantIdStr = assistantId.toString();
        String nowIso = formatTimestamp(now);
        String runIdStr = sourceRunId == null ? "" : sourceRunId.toString();

        // Precompute embeddings outside the Neo4j write transaction so network calls never hold DB locks.
        List<double[]> subjectVectors = new ArrayList<>(facts.size());
        List<double[]> objectVectors = new ArrayList<>(facts.size());
        List<double[]> factVectors = new ArrayList<>(facts.size());
        for (GraphFactUpsert factUpsert : facts) {
            subjectVectors.add(embedText(buildEntityEmbedText(
                    factUpsert.subject(), factUpsert.subjectAliases(), factUpsert.subjectSummary())));
            objectVectors.add(embedText(buildEntityEmbedText(
                    factUpsert.object(), factUpsert.objectAliases(), factUpsert.objectSummary())));
            factVectors.add(embedText(factUpsert.fact()));
        }

        try (Session session = openSession()) {
            return session.executeWrite(tx -> {
                Map<UUID, GraphEntity> savedEntities = new LinkedHashMap<>();
                List<GraphEdge> savedEdges = new ArrayList<>(facts.size());
                int invalidatedTotal = 0;

                for (int i = 0; i < facts.size(); i++) {
                    GraphFactUpsert factUpsert = facts.get(i);
                    GraphEntity subject = mergeEntity(
                            tx, userIdStr, assistantIdStr, factUpsert.subject(), factUpsert.subjectType(),
                            factUpsert.subjectAliases(), factUpsert.subjectIdentifiers(), factUpsert.subjectSummary(),
                            subjectVectors.get(i), nowIso);
                    GraphEntity object = mergeEntity(
                            tx, userIdStr, assistantIdStr, factUpsert.object(), factUpsert.objectType(),
                            factUpsert.objectAliases(), factUpsert.objectIdentifiers(), factUpsert.objectSummary(),
                            objectVectors.get(i), nowIso);
                    savedEntities.put(subject.id(), subject);
                    savedEntities.put(object.id(), object);

                    if (!factUpsert.supersedesEdgeIds().isEmpty()) {
                        List<String> supersededIds = factUpsert.supersedesEdgeIds().stream().map(UUID::toString).toList();
                        Record invalidatedRecord = tx.run("""
                                MATCH (:Entity)-[r:RELATES_TO]->(:Entity)
                                WHERE r.user_id = $userId AND r.assistant_id = $assistantId
                                  AND r.id IN $edgeIds
                                  AND r.invalid_at IS NULL
                                SET r.invalid_at = $now,
                                    r.expired_at = $now,
                                    r.invalidation_reason = 'superseded'
                                RETURN count(r) AS cnt
                                """,
                                Map.of("userId", userIdStr, "assistantId", assistantIdStr,
                                        "edgeIds", supersededIds, "now", nowIso)).single();
                        invalidatedTotal += invalidatedRecord.get("cnt").asInt(0);
                    }

                    UUID edgeId = UuidV7.next();
                    String validAtIso = formatTimestamp(factUpsert.validAt() == null ? now : factUpsert.validAt());
                    Map<String, Object> edgeParams = new LinkedHashMap<>();
                    edgeParams.put("userId", userIdStr);
                    edgeParams.put("assistantId", assistantIdStr);
                    edgeParams.put("subjectId", subject.id().toString());
                    edgeParams.put("objectId", object.id().toString());
                    edgeParams.put("edgeId", edgeId.toString());
                    edgeParams.put("predicate", factUpsert.predicate());
                    edgeParams.put("fact", factUpsert.fact());
                    edgeParams.put("validAt", validAtIso);
                    edgeParams.put("createdAt", nowIso);
                    edgeParams.put("sourceRunId", runIdStr);
                    edgeParams.put("sourceEpoch", sourceEpoch);
                    edgeParams.put("sourceItemId", sourceItemId);
                    edgeParams.put("embedding", factVectors.get(i));

                    Record edgeRecord = tx.run("""
                            MATCH (s:Entity {id: $subjectId, assistant_id: $assistantId, user_id: $userId})
                            MATCH (o:Entity {id: $objectId, assistant_id: $assistantId, user_id: $userId})
                            CREATE (s)-[r:RELATES_TO {
                              id: $edgeId,
                              user_id: $userId,
                              assistant_id: $assistantId,
                              predicate: $predicate,
                              fact: $fact,
                              valid_at: $validAt,
                              invalid_at: null,
                              created_at: $createdAt,
                              expired_at: null,
                              invalidation_reason: '',
                              source_run_id: $sourceRunId,
                              source_epoch: $sourceEpoch,
                              source_item_id: $sourceItemId
                            }]->(o)
                            FOREACH (_ IN CASE WHEN $embedding IS NOT NULL THEN [1] ELSE [] END |
                              SET r.embedding = $embedding
                            )
                            RETURN r, s.id AS srcId, s.name AS srcName, o.id AS dstId, o.name AS dstName
                            """, edgeParams).single();
                    savedEdges.add(mapEdge(edgeRecord));
                }

                return new GraphUpsertResult(
                        List.copyOf(savedEntities.values()),
                        List.copyOf(savedEdges),
                        invalidatedTotal);
            });
        }
    }

    @Override
    public GraphInvalidateResult invalidate(UUID userId, UUID assistantId, GraphInvalidateRequest request) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        if (request == null) {
            return GraphInvalidateResult.zero();
        }
        ensureSchema();

        String userIdStr = userId.toString();
        String assistantIdStr = assistantId.toString();
        String nowIso = formatTimestamp(clock.instant());
        String reason = request.reason();

        try (Session session = openSession()) {
            return session.executeWrite(tx -> {
                int invalidated = 0;
                int merged = 0;

                if (!request.edgeIds().isEmpty()) {
                    List<String> edgeIdStrings = request.edgeIds().stream().map(UUID::toString).toList();
                    Record countRecord = tx.run("""
                            MATCH (:Entity)-[rel:RELATES_TO]->(:Entity)
                            WHERE rel.user_id = $userId AND rel.assistant_id = $assistantId
                              AND rel.id IN $edgeIds
                              AND rel.invalid_at IS NULL
                            SET rel.invalid_at = $now,
                                rel.expired_at = $now,
                                rel.invalidation_reason = $reason
                            RETURN count(rel) AS cnt
                            """, Map.of("userId", userIdStr, "assistantId", assistantIdStr,
                            "edgeIds", edgeIdStrings, "now", nowIso, "reason", reason)).single();
                    invalidated += countRecord.get("cnt").asInt(0);
                }

                for (GraphTripleMatcher triple : request.triples()) {
                    String normalizedSubject = normalizeName(triple.subject());
                    String normalizedObject = normalizeName(triple.object());
                    String predicateLower = triple.predicate().toLowerCase(Locale.ROOT);
                    Record countRecord = tx.run("""
                            MATCH (s:Entity {user_id: $userId, assistant_id: $assistantId})
                                  -[rel:RELATES_TO {user_id: $userId, assistant_id: $assistantId}]->
                                  (o:Entity {user_id: $userId, assistant_id: $assistantId})
                            WHERE (s.normalized_name = $subjectNorm OR any(a IN coalesce(s.aliases, []) WHERE toLower(a) = $subjectNorm))
                              AND (o.normalized_name = $objectNorm OR any(a IN coalesce(o.aliases, []) WHERE toLower(a) = $objectNorm))
                              AND toLower(rel.predicate) = $predicate
                              AND rel.invalid_at IS NULL
                            SET rel.invalid_at = $now,
                                rel.expired_at = $now,
                                rel.invalidation_reason = $reason
                            RETURN count(rel) AS cnt
                            """, Map.of(
                            "userId", userIdStr, "assistantId", assistantIdStr,
                            "subjectNorm", normalizedSubject, "objectNorm", normalizedObject,
                            "predicate", predicateLower,
                            "now", nowIso, "reason", reason)).single();
                    invalidated += countRecord.get("cnt").asInt(0);
                }

                GraphEntityMergeSpec mergeSpec = request.mergeEntities();
                if (mergeSpec != null && !mergeSpec.merge().isEmpty()) {
                    merged = executeEntityMerge(tx, userIdStr, assistantIdStr, mergeSpec, nowIso);
                }

                return new GraphInvalidateResult(invalidated, merged);
            });
        }
    }

    @Override
    public GraphEpisode recordEpisode(UUID userId, UUID assistantId, GraphEpisodeRecordRequest request) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        DomainPreconditions.requireNonNull(request, "request");
        ensureSchema();

        Instant now = clock.instant();
        Instant startedAt = request.startedAt() == null ? now : request.startedAt();
        Instant endedAt = request.endedAt() == null ? now : request.endedAt();
        UUID episodeId = UuidV7.next();
        String uid = userId.toString();
        String aid = assistantId.toString();
        double[] vector = embedText(request.title() + "\n" + request.summary());

        try (Session session = openSession()) {
            return session.executeWrite(tx -> {
                Map<String, Object> params = new LinkedHashMap<>();
                params.put("id", episodeId.toString());
                params.put("uid", uid);
                params.put("aid", aid);
                params.put("title", request.title());
                params.put("summary", request.summary());
                params.put("startedAt", formatTimestamp(startedAt));
                params.put("endedAt", formatTimestamp(endedAt));
                params.put("epoch", request.epoch());
                params.put("startItemId", request.startItemId());
                params.put("endItemId", request.endItemId());
                params.put("startSeq", request.startSeq());
                params.put("endSeq", request.endSeq());
                params.put("runIds", request.runIds());
                params.put("embedding", vector);

                tx.run("""
                        CREATE (ep:Episode {
                          id: $id,
                          user_id: $uid,
                          assistant_id: $aid,
                          title: $title,
                          summary: $summary,
                          started_at: $startedAt,
                          ended_at: $endedAt,
                          epoch: $epoch,
                          start_item_id: $startItemId,
                          end_item_id: $endItemId,
                          start_seq: $startSeq,
                          end_seq: $endSeq,
                          run_ids: $runIds
                        })
                        FOREACH (_ IN CASE WHEN $embedding IS NOT NULL THEN [1] ELSE [] END |
                          SET ep.embedding = $embedding
                        )
                        """, params).consume();

                // Chain onto previous latest episode for this assistant via :NEXT
                tx.run("""
                        MATCH (prev:Episode {user_id: $uid, assistant_id: $aid})
                        WHERE prev.id <> $id
                        WITH prev ORDER BY prev.ended_at DESC, prev.id DESC LIMIT 1
                        MATCH (curr:Episode {id: $id, user_id: $uid, assistant_id: $aid})
                        MERGE (prev)-[:NEXT]->(curr)
                        """, Map.of("uid", uid, "aid", aid, "id", episodeId.toString())).consume();

                List<String> linkedEntityNames = new ArrayList<>();
                for (String entityName : request.mentionedEntities()) {
                    GraphEntity entity = mergeEntity(
                            tx, uid, aid, entityName, "concept",
                            List.of(), List.of(), "", null, formatTimestamp(now));
                    tx.run("""
                            MATCH (ep:Episode {id: $epId, user_id: $uid, assistant_id: $aid})
                            MATCH (e:Entity {id: $entityId, user_id: $uid, assistant_id: $aid})
                            MERGE (ep)-[:MENTIONS]->(e)
                            """, Map.of(
                            "epId", episodeId.toString(),
                            "entityId", entity.id().toString(),
                            "uid", uid,
                            "aid", aid)).consume();
                    linkedEntityNames.add(entity.name());
                }

                return new GraphEpisode(
                        episodeId, userId, assistantId,
                        request.title(), request.summary(),
                        startedAt, endedAt,
                        request.epoch(), request.startItemId(), request.endItemId(),
                        request.startSeq(), request.endSeq(),
                        request.runIds(), List.copyOf(linkedEntityNames));
            });
        }
    }

    @Override
    public GraphSearchResult search(UUID userId, UUID assistantId, GraphSearchRequest request) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        if (request == null) {
            return GraphSearchResult.empty();
        }
        ensureSchema();

        String uid = userId.toString();
        String aid = assistantId.toString();
        int limit = request.limit();
        double[] queryVector = request.query().isBlank() ? null : embedText(request.query());
        List<String> lookupTerms = buildLookupTerms(request.query(), request.entityNames());
        String timeFromIso = request.timeFrom() == null ? null : formatTimestamp(request.timeFrom());
        String timeToIso = request.timeTo() == null ? null : formatTimestamp(request.timeTo());

        try (Session session = openSession()) {
            return session.executeRead(tx -> {
                Map<UUID, GraphEntity> entities = new LinkedHashMap<>();
                Map<UUID, GraphEdge> edges = new LinkedHashMap<>();
                Map<UUID, GraphEpisode> episodes = new LinkedHashMap<>();

                // 1. Exact / alias / identifier / substring entity match
                if (!lookupTerms.isEmpty()) {
                    List<Record> matchedEntities = tx.run("""
                            MATCH (e:Entity {user_id: $uid, assistant_id: $aid})
                            WHERE any(term IN $terms WHERE
                                e.normalized_name = term
                                OR any(a IN coalesce(e.aliases, []) WHERE toLower(a) = term OR toLower(a) CONTAINS term)
                                OR any(idv IN coalesce(e.identifiers, []) WHERE toLower(idv) CONTAINS term)
                                OR e.normalized_name CONTAINS term
                                OR toLower(coalesce(e.summary, '')) CONTAINS term)
                            RETURN e
                            ORDER BY e.updated_at DESC
                            LIMIT $limit
                            """, Map.of("uid", uid, "aid", aid, "terms", lookupTerms, "limit", limit)).list();
                    for (Record r : matchedEntities) {
                        GraphEntity ge = mapEntity(r.get("e"));
                        entities.putIfAbsent(ge.id(), ge);
                    }
                }

                // 2. Native Neo4j HNSW vector kNN search (gracefully skipped if vector unavailable or index absent)
                if (queryVector != null) {
                    int candidateK = Math.min(100, Math.max(limit * 4, 20));
                    queryVectorEntities(tx, uid, aid, queryVector, candidateK, limit, entities);
                    queryVectorEdges(tx, uid, aid, queryVector, candidateK, limit, request.includeExpired(),
                            timeFromIso, timeToIso, edges);
                    queryVectorEpisodes(tx, uid, aid, queryVector, candidateK, limit, timeFromIso, timeToIso, episodes);
                }

                // 3. Direct edge fact/predicate substring search (fallback / complement to vector)
                if (!lookupTerms.isEmpty() && edges.size() < limit) {
                    Map<String, Object> edgeSearchParams = new LinkedHashMap<>();
                    edgeSearchParams.put("uid", uid);
                    edgeSearchParams.put("aid", aid);
                    edgeSearchParams.put("terms", lookupTerms);
                    edgeSearchParams.put("includeExpired", request.includeExpired());
                    edgeSearchParams.put("timeFrom", timeFromIso);
                    edgeSearchParams.put("timeTo", timeToIso);
                    edgeSearchParams.put("limit", limit);
                    List<Record> edgeRecs = tx.run("""
                            MATCH (s:Entity {user_id: $uid, assistant_id: $aid})
                                  -[r:RELATES_TO {user_id: $uid, assistant_id: $aid}]->
                                  (o:Entity {user_id: $uid, assistant_id: $aid})
                            WHERE ($includeExpired OR (r.invalid_at IS NULL AND r.expired_at IS NULL))
                              AND ($timeFrom IS NULL OR r.valid_at >= $timeFrom)
                              AND ($timeTo IS NULL OR r.valid_at <= $timeTo)
                              AND any(term IN $terms WHERE
                                  toLower(r.fact) CONTAINS term
                                  OR toLower(r.predicate) CONTAINS term)
                            RETURN r, s.id AS srcId, s.name AS srcName, o.id AS dstId, o.name AS dstName
                            ORDER BY r.created_at DESC
                            LIMIT $limit
                            """, edgeSearchParams).list();
                    for (Record r : edgeRecs) {
                        GraphEdge ge = mapEdge(r);
                        edges.putIfAbsent(ge.id(), ge);
                    }
                }

                // 4. Multi-hop graph traversal (1..3 hops) from matched seed entities
                if (!entities.isEmpty()) {
                    List<String> seedIds = entities.keySet().stream().map(UUID::toString).toList();
                    String hopQuery = """
                            MATCH (seed:Entity {user_id: $uid, assistant_id: $aid})
                            WHERE seed.id IN $seedIds
                            MATCH p = (seed)-[rels:RELATES_TO*1..%d]-(other:Entity {user_id: $uid, assistant_id: $aid})
                            WHERE all(rel IN rels WHERE rel.user_id = $uid AND rel.assistant_id = $aid
                                AND ($includeExpired OR (rel.invalid_at IS NULL AND rel.expired_at IS NULL))
                                AND ($timeFrom IS NULL OR rel.valid_at >= $timeFrom)
                                AND ($timeTo IS NULL OR rel.valid_at <= $timeTo))
                            UNWIND rels AS r
                            WITH DISTINCT r
                            MATCH (s:Entity)-[r]->(o:Entity)
                            RETURN r, s, o, s.id AS srcId, s.name AS srcName, o.id AS dstId, o.name AS dstName
                            ORDER BY r.created_at DESC
                            LIMIT $limit
                            """.formatted(request.hops());
                    Map<String, Object> hopParams = new LinkedHashMap<>();
                    hopParams.put("uid", uid);
                    hopParams.put("aid", aid);
                    hopParams.put("seedIds", seedIds);
                    hopParams.put("includeExpired", request.includeExpired());
                    hopParams.put("timeFrom", timeFromIso);
                    hopParams.put("timeTo", timeToIso);
                    hopParams.put("limit", limit);

                    for (Record r : tx.run(hopQuery, hopParams).list()) {
                        GraphEdge edge = mapEdge(r);
                        edges.putIfAbsent(edge.id(), edge);
                        GraphEntity src = mapEntity(r.get("s"));
                        GraphEntity dst = mapEntity(r.get("o"));
                        entities.putIfAbsent(src.id(), src);
                        entities.putIfAbsent(dst.id(), dst);
                    }

                    // 5. Episodes linked to matched entities via :MENTIONS
                    Map<String, Object> epMentionParams = new LinkedHashMap<>();
                    epMentionParams.put("uid", uid);
                    epMentionParams.put("aid", aid);
                    epMentionParams.put("seedIds", seedIds);
                    epMentionParams.put("timeFrom", timeFromIso);
                    epMentionParams.put("timeTo", timeToIso);
                    epMentionParams.put("limit", limit);
                    List<Record> mentionedEps = tx.run("""
                            MATCH (ep:Episode {user_id: $uid, assistant_id: $aid})-[:MENTIONS]->(e:Entity)
                            WHERE e.id IN $seedIds
                              AND ($timeFrom IS NULL OR ep.ended_at >= $timeFrom)
                              AND ($timeTo IS NULL OR ep.started_at <= $timeTo)
                            WITH DISTINCT ep
                            OPTIONAL MATCH (ep)-[:MENTIONS]->(me:Entity)
                            RETURN ep, collect(DISTINCT me.name) AS mentioned
                            ORDER BY ep.ended_at DESC
                            LIMIT $limit
                            """, epMentionParams).list();
                    for (Record r : mentionedEps) {
                        GraphEpisode ep = mapEpisode(r);
                        episodes.putIfAbsent(ep.id(), ep);
                    }
                }

                // 6. Episode substring / timeline fallback (answers "what did we discuss recently/yesterday?")
                if (episodes.size() < limit) {
                    Map<String, Object> epParams = new LinkedHashMap<>();
                    epParams.put("uid", uid);
                    epParams.put("aid", aid);
                    epParams.put("terms", lookupTerms);
                    epParams.put("timeFrom", timeFromIso);
                    epParams.put("timeTo", timeToIso);
                    epParams.put("limit", limit);
                    List<Record> epRecs;
                    if (!lookupTerms.isEmpty() && timeFromIso == null && timeToIso == null) {
                        epRecs = tx.run("""
                                MATCH (ep:Episode {user_id: $uid, assistant_id: $aid})
                                WHERE any(term IN $terms WHERE
                                    toLower(ep.title) CONTAINS term
                                    OR toLower(ep.summary) CONTAINS term)
                                OPTIONAL MATCH (ep)-[:MENTIONS]->(me:Entity)
                                RETURN ep, collect(DISTINCT me.name) AS mentioned
                                ORDER BY ep.ended_at DESC
                                LIMIT $limit
                                """, epParams).list();
                    } else if (timeFromIso != null || timeToIso != null || lookupTerms.isEmpty()) {
                        epRecs = tx.run("""
                                MATCH (ep:Episode {user_id: $uid, assistant_id: $aid})
                                WHERE ($timeFrom IS NULL OR ep.ended_at >= $timeFrom)
                                  AND ($timeTo IS NULL OR ep.started_at <= $timeTo)
                                OPTIONAL MATCH (ep)-[:MENTIONS]->(me:Entity)
                                RETURN ep, collect(DISTINCT me.name) AS mentioned
                                ORDER BY ep.ended_at DESC
                                LIMIT $limit
                                """, epParams).list();
                    } else {
                        epRecs = List.of();
                    }
                    for (Record r : epRecs) {
                        GraphEpisode ep = mapEpisode(r);
                        episodes.putIfAbsent(ep.id(), ep);
                    }
                }

                return new GraphSearchResult(
                        cap(entities.values(), limit),
                        cap(edges.values(), limit),
                        cap(episodes.values(), limit));
            });
        }
    }

    private static String formatTimestamp(Instant instant) {
        return ISO_UTC_MILLIS.format(instant);
    }

    private void queryVectorEntities(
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

    private void queryVectorEdges(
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

    private void queryVectorEpisodes(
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

    private GraphEntity mergeEntity(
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
        String normalized = normalizeName(name);
        UUID newId = UuidV7.next();

        // First check if an entity with this normalized_name already exists so we can union lists cleanly.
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
                FOREACH (_ IN CASE WHEN $embedding IS NOT NULL THEN [1] ELSE [] END |
                  SET e.embedding = $embedding
                )
                RETURN e
                """, params).single();
        return mapEntity(rec.get("e"));
    }

    private int executeEntityMerge(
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
            return 0;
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

                // Re-point outgoing RELATES_TO edges
                tx.run("""
                        MATCH (d:Entity {id: $dupId, user_id: $uid, assistant_id: $aid})-[r:RELATES_TO]->(dst:Entity)
                        WHERE dst.id <> $keepId
                        MATCH (k:Entity {id: $keepId, user_id: $uid, assistant_id: $aid})
                        CREATE (k)-[nr:RELATES_TO]->(dst)
                        SET nr = properties(r)
                        """, Map.of("dupId", dup.id().toString(), "keepId", keep.id().toString(), "uid", uid, "aid", aid))
                        .consume();

                // Re-point incoming RELATES_TO edges
                tx.run("""
                        MATCH (src:Entity)-[r:RELATES_TO]->(d:Entity {id: $dupId, user_id: $uid, assistant_id: $aid})
                        WHERE src.id <> $keepId
                        MATCH (k:Entity {id: $keepId, user_id: $uid, assistant_id: $aid})
                        CREATE (src)-[nr:RELATES_TO]->(k)
                        SET nr = properties(r)
                        """, Map.of("dupId", dup.id().toString(), "keepId", keep.id().toString(), "uid", uid, "aid", aid))
                        .consume();

                // Re-point incoming Episode MENTIONS edges
                tx.run("""
                        MATCH (ep:Episode)-[m:MENTIONS]->(d:Entity {id: $dupId, user_id: $uid, assistant_id: $aid})
                        MATCH (k:Entity {id: $keepId, user_id: $uid, assistant_id: $aid})
                        MERGE (ep)-[:MENTIONS]->(k)
                        """, Map.of("dupId", dup.id().toString(), "keepId", keep.id().toString(), "uid", uid, "aid", aid))
                        .consume();

                // Delete duplicate entity
                tx.run("""
                        MATCH (d:Entity {id: $dupId, user_id: $uid, assistant_id: $aid})
                        DETACH DELETE d
                        """, Map.of("dupId", dup.id().toString(), "uid", uid, "aid", aid)).consume();
                mergedCount++;
            }
        }

        if (mergedCount > 0) {
            tx.run("""
                    MATCH (k:Entity {id: $keepId, user_id: $uid, assistant_id: $aid})
                    SET k.aliases = $aliases,
                        k.identifiers = $identifiers,
                        k.summary = $summary,
                        k.updated_at = $now
                    """, Map.of(
                    "keepId", keep.id().toString(),
                    "uid", uid,
                    "aid", aid,
                    "aliases", aliases,
                    "identifiers", identifiers,
                    "summary", summary,
                    "now", nowIso)).consume();
        }
        return mergedCount;
    }

    private List<String> buildLookupTerms(String query, List<String> entityNames) {
        Set<String> terms = new LinkedHashSet<>();
        if (entityNames != null) {
            for (String name : entityNames) {
                String norm = normalizeName(name);
                if (!norm.isEmpty()) {
                    terms.add(norm);
                }
            }
        }
        if (query != null && !query.isBlank()) {
            String normQ = normalizeName(query);
            if (!normQ.isEmpty()) {
                terms.add(normQ);
            }
            for (String token : query.trim().split("\\s+")) {
                if (token.length() >= 2) {
                    String nt = normalizeName(token);
                    if (!nt.isEmpty()) {
                        terms.add(nt);
                    }
                }
            }
        }
        return List.copyOf(terms);
    }

    private static String normalizeName(String raw) {
        if (raw == null) {
            return "";
        }
        return raw.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
    }

    private static List<String> mergeDistinct(List<String> existing, List<String> incoming) {
        Set<String> merged = new LinkedHashSet<>();
        if (existing != null) {
            for (String s : existing) {
                if (s != null && !s.isBlank()) {
                    merged.add(s.trim());
                }
            }
        }
        if (incoming != null) {
            for (String s : incoming) {
                if (s != null && !s.isBlank()) {
                    merged.add(s.trim());
                }
            }
        }
        return new ArrayList<>(merged);
    }

    private double[] embedText(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        Optional<float[]> opt = embeddingPort.embed(text);
        if (opt.isEmpty()) {
            return null;
        }
        float[] src = opt.get();
        if (src.length == 0) {
            return null;
        }
        double[] dst = new double[src.length];
        for (int i = 0; i < src.length; i++) {
            dst[i] = src[i];
        }
        return dst;
    }

    private static String buildEntityEmbedText(String name, List<String> aliases, String summary) {
        StringBuilder sb = new StringBuilder();
        if (name != null) {
            sb.append(name.trim());
        }
        if (aliases != null && !aliases.isEmpty()) {
            sb.append(" (").append(String.join(", ", aliases)).append(')');
        }
        if (summary != null && !summary.isBlank()) {
            sb.append(": ").append(summary.trim());
        }
        return sb.toString().trim();
    }

    private Session openSession() {
        return driver.session(SessionConfig.forDatabase(database));
    }

    private static GraphEntity mapEntity(Value nodeVal) {
        var n = nodeVal.asNode();
        return new GraphEntity(
                UUID.fromString(n.get("id").asString()),
                UUID.fromString(n.get("user_id").asString()),
                UUID.fromString(n.get("assistant_id").asString()),
                n.get("name").asString(""),
                n.get("normalized_name").asString(""),
                n.get("entity_type").asString("concept"),
                stringList(n.get("aliases")),
                stringList(n.get("identifiers")),
                n.get("summary").asString(""),
                parseInstant(n.get("created_at"), Instant.EPOCH),
                parseInstant(n.get("updated_at"), Instant.EPOCH));
    }

    private static GraphEdge mapEdge(Record rec) {
        var r = rec.get("r").asRelationship();
        String runIdRaw = r.get("source_run_id").asString("");
        UUID sourceRunId = runIdRaw.isBlank() ? null : UUID.fromString(runIdRaw);
        Integer sourceEpoch = r.get("source_epoch").isNull() ? null : r.get("source_epoch").asInt();
        Long sourceItemId = r.get("source_item_id").isNull() ? null : r.get("source_item_id").asLong();

        return new GraphEdge(
                UUID.fromString(r.get("id").asString()),
                UUID.fromString(r.get("user_id").asString()),
                UUID.fromString(r.get("assistant_id").asString()),
                UUID.fromString(rec.get("srcId").asString()),
                rec.get("srcName").asString(""),
                UUID.fromString(rec.get("dstId").asString()),
                rec.get("dstName").asString(""),
                r.get("predicate").asString(""),
                r.get("fact").asString(""),
                parseInstant(r.get("valid_at"), null),
                parseInstant(r.get("invalid_at"), null),
                parseInstant(r.get("created_at"), Instant.EPOCH),
                parseInstant(r.get("expired_at"), null),
                r.get("invalidation_reason").asString(""),
                sourceRunId,
                sourceEpoch,
                sourceItemId);
    }

    private static GraphEpisode mapEpisode(Record rec) {
        var ep = rec.get("ep").asNode();
        List<String> mentioned = rec.containsKey("mentioned") ? stringList(rec.get("mentioned")) : List.of();
        return new GraphEpisode(
                UUID.fromString(ep.get("id").asString()),
                UUID.fromString(ep.get("user_id").asString()),
                UUID.fromString(ep.get("assistant_id").asString()),
                ep.get("title").asString(""),
                ep.get("summary").asString(""),
                parseInstant(ep.get("started_at"), Instant.EPOCH),
                parseInstant(ep.get("ended_at"), Instant.EPOCH),
                ep.get("epoch").isNull() ? null : ep.get("epoch").asInt(),
                ep.get("start_item_id").isNull() ? null : ep.get("start_item_id").asLong(),
                ep.get("end_item_id").isNull() ? null : ep.get("end_item_id").asLong(),
                ep.get("start_seq").isNull() ? null : ep.get("start_seq").asLong(),
                ep.get("end_seq").isNull() ? null : ep.get("end_seq").asLong(),
                stringList(ep.get("run_ids")),
                mentioned);
    }

    private static List<String> stringList(Value v) {
        if (v == null || v.isNull()) {
            return List.of();
        }
        return v.asList(val -> val == null || val.isNull() ? "" : val.asString(""))
                .stream()
                .filter(s -> !s.isBlank())
                .toList();
    }

    private static Instant parseInstant(Value v, Instant fallback) {
        if (v == null || v.isNull()) {
            return fallback;
        }
        String s = v.asString("");
        if (s.isBlank()) {
            return fallback;
        }
        return Instant.parse(s);
    }

    private static <T> List<T> cap(java.util.Collection<T> col, int limit) {
        if (col.size() <= limit) {
            return List.copyOf(col);
        }
        List<T> list = new ArrayList<>(limit);
        int count = 0;
        for (T item : col) {
            if (count++ >= limit) {
                break;
            }
            list.add(item);
        }
        return List.copyOf(list);
    }

    @Override
    public void close() {
        if (ownsDriver) {
            driver.close();
        }
    }
}
