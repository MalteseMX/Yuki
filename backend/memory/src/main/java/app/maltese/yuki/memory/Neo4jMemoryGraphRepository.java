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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static app.maltese.yuki.memory.Neo4jMemoryMapper.buildEntityEmbedText;
import static app.maltese.yuki.memory.Neo4jMemoryMapper.buildLookupTerms;
import static app.maltese.yuki.memory.Neo4jMemoryMapper.containsMention;
import static app.maltese.yuki.memory.Neo4jMemoryMapper.formatTimestamp;
import static app.maltese.yuki.memory.Neo4jMemoryMapper.mapEdge;
import static app.maltese.yuki.memory.Neo4jMemoryMapper.mapEntity;
import static app.maltese.yuki.memory.Neo4jMemoryMapper.mapEpisode;
import static app.maltese.yuki.memory.Neo4jMemoryMapper.mergeDistinct;
import static app.maltese.yuki.memory.Neo4jMemoryMapper.normalizeName;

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

    static final String IDX_ENTITY_VECTOR = Neo4jMemorySchema.IDX_ENTITY_VECTOR;
    static final String IDX_EDGE_VECTOR = Neo4jMemorySchema.IDX_EDGE_VECTOR;
    static final String IDX_EPISODE_VECTOR = Neo4jMemorySchema.IDX_EPISODE_VECTOR;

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
                Neo4jMemorySchema.ensure(session, embeddingDimensions);
                schemaEnsured.set(true);
            }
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

        // Precompute all embeddings in one batch outside the Neo4j write transaction so network calls never hold DB locks.
        List<String> textsToEmbed = new ArrayList<>(facts.size() * 3);
        for (GraphFactUpsert factUpsert : facts) {
            textsToEmbed.add(buildEntityEmbedText(
                    factUpsert.subject(), factUpsert.subjectAliases(), factUpsert.subjectSummary()));
            textsToEmbed.add(buildEntityEmbedText(
                    factUpsert.object(), factUpsert.objectAliases(), factUpsert.objectSummary()));
            textsToEmbed.add(factUpsert.fact());
        }
        List<double[]> batchedVectors = embedTexts(textsToEmbed);
        List<double[]> subjectVectors = new ArrayList<>(facts.size());
        List<double[]> objectVectors = new ArrayList<>(facts.size());
        List<double[]> factVectors = new ArrayList<>(facts.size());
        for (int i = 0; i < facts.size(); i++) {
            subjectVectors.add(batchedVectors.get(i * 3));
            objectVectors.add(batchedVectors.get(i * 3 + 1));
            factVectors.add(batchedVectors.get(i * 3 + 2));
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
                    String predicateLower = factUpsert.predicate().toLowerCase(Locale.ROOT);
                    String factLower = normalizeName(factUpsert.fact());
                    Map<String, Object> dedupParams = new LinkedHashMap<>();
                    dedupParams.put("userId", userIdStr);
                    dedupParams.put("assistantId", assistantIdStr);
                    dedupParams.put("subjectId", subject.id().toString());
                    dedupParams.put("objectId", object.id().toString());
                    dedupParams.put("predicateLower", predicateLower);
                    dedupParams.put("factLower", factLower);
                    dedupParams.put("fact", factUpsert.fact());
                    dedupParams.put("validAt", validAtIso);
                    dedupParams.put("sourceRunId", runIdStr);
                    dedupParams.put("sourceEpoch", sourceEpoch);
                    dedupParams.put("sourceItemId", sourceItemId);
                    dedupParams.put("embedding", factVectors.get(i));

                    // Deduplicate against existing active edge for the same (subject, predicate, object)
                    // with identical normalized fact text or near-identical cosine similarity (>= 0.96).
                    List<Record> existingEdges = tx.run("""
                            MATCH (s:Entity {id: $subjectId, assistant_id: $assistantId, user_id: $userId})
                                  -[r:RELATES_TO {assistant_id: $assistantId, user_id: $userId}]->
                                  (o:Entity {id: $objectId, assistant_id: $assistantId, user_id: $userId})
                            WHERE r.invalid_at IS NULL AND r.expired_at IS NULL
                              AND toLower(r.predicate) = $predicateLower
                              AND (
                                toLower(trim(r.fact)) = $factLower
                                OR ($embedding IS NOT NULL AND r.embedding IS NOT NULL
                                    AND size(r.embedding) = size($embedding)
                                    AND vector.similarity.cosine(r.embedding, $embedding) >= 0.96)
                              )
                            SET r.fact = $fact,
                                r.source_run_id = $sourceRunId,
                                r.source_epoch = $sourceEpoch,
                                r.source_item_id = $sourceItemId,
                                r.valid_at = CASE WHEN r.valid_at IS NULL OR $validAt > r.valid_at THEN $validAt ELSE r.valid_at END
                            FOREACH (_ IN CASE WHEN $embedding IS NOT NULL THEN [1] ELSE [] END |
                              SET r.embedding = $embedding
                            )
                            RETURN r, s.id AS srcId, s.name AS srcName, o.id AS dstId, o.name AS dstName
                            LIMIT 1
                            """, dedupParams).list();

                    if (!existingEdges.isEmpty()) {
                        savedEdges.add(mapEdge(existingEdges.get(0)));
                        continue;
                    }

                    Map<String, Object> edgeParams = new LinkedHashMap<>(dedupParams);
                    edgeParams.put("edgeId", edgeId.toString());
                    edgeParams.put("predicate", factUpsert.predicate());
                    edgeParams.put("createdAt", nowIso);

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

        record InvalidateTxOutcome(int invalidated, int merged, GraphEntity updatedKeep) {
        }

        InvalidateTxOutcome txOutcome;
        try (Session session = openSession()) {
            txOutcome = session.executeWrite(tx -> {
                int invalidated = 0;
                int merged = 0;
                GraphEntity updatedKeep = null;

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
                    Neo4jEntityMerger.MergeOutcome mergeOutcome =
                            executeEntityMerge(tx, userIdStr, assistantIdStr, mergeSpec, nowIso);
                    merged = mergeOutcome.mergedCount();
                    updatedKeep = mergeOutcome.updatedKeep();
                }

                return new InvalidateTxOutcome(invalidated, merged, updatedKeep);
            });
        }

        // Recompute keep entity embedding outside the write transaction so merged aliases/summary are vector-searchable.
        if (txOutcome.updatedKeep() != null) {
            GraphEntity keep = txOutcome.updatedKeep();
            double[] refreshedVec = embedText(buildEntityEmbedText(keep.name(), keep.aliases(), keep.summary()));
            if (refreshedVec != null) {
                try (Session session = openSession()) {
                    session.executeWrite(tx -> {
                        tx.run("""
                                MATCH (k:Entity {id: $keepId, user_id: $uid, assistant_id: $aid})
                                SET k.embedding = $embedding
                                """, Map.of(
                                "keepId", keep.id().toString(),
                                "uid", userIdStr,
                                "aid", assistantIdStr,
                                "embedding", refreshedVec)).consume();
                        return null;
                    });
                }
            }
        }
        return new GraphInvalidateResult(txOutcome.invalidated(), txOutcome.merged());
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
        // Batch-embed episode summary + mentioned entity names outside the write transaction.
        List<String> mentionedNames = request.mentionedEntities();
        List<String> batchInputs = new ArrayList<>(1 + mentionedNames.size());
        batchInputs.add(request.title() + "\n" + request.summary());
        for (String entityName : mentionedNames) {
            batchInputs.add(buildEntityEmbedText(entityName, List.of(), ""));
        }
        List<double[]> batchVectors = embedTexts(batchInputs);
        double[] vector = batchVectors.get(0);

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
                for (int i = 0; i < mentionedNames.size(); i++) {
                    String entityName = mentionedNames.get(i);
                    double[] entVec = batchVectors.get(i + 1);
                    GraphEntity entity = Neo4jEntityMerger.mergeEntity(
                            tx, uid, aid, entityName, "concept",
                            List.of(), List.of(), "", entVec, false, formatTimestamp(now));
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
    public Optional<Long> findLatestEpisodeEndItemId(UUID userId, UUID assistantId, int epoch) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        if (epoch <= 0) {
            return Optional.empty();
        }
        ensureSchema();
        try (Session session = openSession()) {
            return session.executeRead(tx -> {
                List<Record> recs = tx.run("""
                        MATCH (ep:Episode {user_id: $uid, assistant_id: $aid, epoch: $epoch})
                        WHERE ep.end_item_id IS NOT NULL
                        RETURN max(ep.end_item_id) AS maxEnd
                        """, Map.of(
                        "uid", userId.toString(),
                        "aid", assistantId.toString(),
                        "epoch", epoch)).list();
                if (recs.isEmpty() || recs.get(0).get("maxEnd").isNull()) {
                    return Optional.empty();
                }
                return Optional.of(recs.get(0).get("maxEnd").asLong());
            });
        }
    }

    private static final double W_ENTITY_LEXICAL = 1.6;
    private static final double W_ENTITY_VECTOR = 1.3;
    private static final double W_ENTITY_HOP = 0.7;

    private static final double W_EDGE_VECTOR = 1.4;
    private static final double W_EDGE_LEXICAL = 1.2;
    private static final double W_EDGE_HOP = 1.0;

    private static final double W_EPISODE_VECTOR = 1.4;
    private static final double W_EPISODE_MENTIONS = 1.1;
    private static final double W_EPISODE_LEXICAL = 0.9;

    @Override
    public GraphSearchResult search(UUID userId, UUID assistantId, GraphSearchRequest request) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        if (request == null) {
            return GraphSearchResult.empty();
        }
        ensureSchema();

        Instant now = clock.instant();
        String uid = userId.toString();
        String aid = assistantId.toString();
        int limit = request.limit();
        int channelLimit = Math.min(60, Math.max(limit * 2, 20));
        double[] queryVector = request.query().isBlank() ? null : embedText(request.query());
        List<String> lookupTerms = buildLookupTerms(request.query(), request.entityNames());
        String timeFromIso = request.timeFrom() == null ? null : formatTimestamp(request.timeFrom());
        String timeToIso = request.timeTo() == null ? null : formatTimestamp(request.timeTo());
        boolean pureTimelineBrowse = request.query().isBlank() && request.entityNames().isEmpty();

        try (Session session = openSession()) {
            return session.executeRead(tx -> {
                MemorySearchRanker<GraphEntity> entityRanker = new MemorySearchRanker<>(now);
                MemorySearchRanker<GraphEdge> edgeRanker = new MemorySearchRanker<>(now);
                MemorySearchRanker<GraphEpisode> episodeRanker = new MemorySearchRanker<>(now);

                // 1. Bidirectional lexical entity match:
                //    - Forward: entity name/alias/identifier/summary contains lookup term (short keyword queries)
                //    - Reverse: full query sentence mentions entity name/alias/identifier (natural-language CJK/mixed phrases)
                String normQuery = normalizeName(request.query());
                if (!lookupTerms.isEmpty() || normQuery.length() >= 2) {
                    Map<String, Object> lexParams = new LinkedHashMap<>();
                    lexParams.put("uid", uid);
                    lexParams.put("aid", aid);
                    lexParams.put("terms", lookupTerms);
                    lexParams.put("normQuery", normQuery);
                    lexParams.put("limit", channelLimit);
                    List<Record> matchedEntities = tx.run("""
                            MATCH (e:Entity {user_id: $uid, assistant_id: $aid})
                            WHERE (size($terms) > 0 AND any(term IN $terms WHERE
                                e.normalized_name = term
                                OR any(a IN coalesce(e.aliases, []) WHERE toLower(a) = term OR toLower(a) CONTAINS term)
                                OR any(idv IN coalesce(e.identifiers, []) WHERE toLower(idv) CONTAINS term)
                                OR e.normalized_name CONTAINS term
                                OR toLower(coalesce(e.summary, '')) CONTAINS term))
                              OR (size($normQuery) >= 2 AND (
                                (size(e.normalized_name) >= 2 AND $normQuery CONTAINS e.normalized_name)
                                OR any(a IN coalesce(e.aliases, []) WHERE size(a) >= 2 AND $normQuery CONTAINS toLower(a))
                                OR any(idv IN coalesce(e.identifiers, []) WHERE size(idv) >= 3 AND $normQuery CONTAINS toLower(idv))
                              ))
                            WITH e,
                                 CASE
                                   WHEN (size($terms) > 0 AND any(term IN $terms WHERE
                                       e.normalized_name = term
                                       OR any(a IN coalesce(e.aliases, []) WHERE toLower(a) = term)
                                       OR any(idv IN coalesce(e.identifiers, []) WHERE toLower(idv) = term))) THEN 3
                                   WHEN (size($normQuery) >= 2 AND (
                                       (size(e.normalized_name) >= 2 AND $normQuery CONTAINS e.normalized_name)
                                       OR any(a IN coalesce(e.aliases, []) WHERE size(a) >= 2 AND $normQuery CONTAINS toLower(a))
                                       OR any(idv IN coalesce(e.identifiers, []) WHERE size(idv) >= 3 AND $normQuery CONTAINS toLower(idv)))) THEN 2
                                   ELSE 1
                                 END AS matchTier
                            RETURN e, matchTier
                            ORDER BY matchTier DESC, e.updated_at DESC
                            LIMIT $limit
                            """, lexParams).list();
                    List<MemorySearchRanker.RankedItem<GraphEntity>> lexicalEntityHits = new ArrayList<>(matchedEntities.size());
                    for (Record r : matchedEntities) {
                        GraphEntity ge = mapEntity(r.get("e"));
                        int tier = r.get("matchTier").asInt(1);
                        if (tier == 2 && !matchesForwardTerms(ge, lookupTerms) && !matchesReverseMention(ge, normQuery)) {
                            // Reject ASCII partial-word false positives (e.g. entity "go" inside "google").
                            continue;
                        }
                        double tierWeight = tier >= 2 ? 1.0 : 0.65;
                        lexicalEntityHits.add(new MemorySearchRanker.RankedItem<>(
                                ge.id(), ge, ge.updatedAt(), tierWeight));
                    }
                    entityRanker.addChannel(lexicalEntityHits, W_ENTITY_LEXICAL);
                }

                // 2. Two-stage tenant-safe Neo4j vector search (HNSW fast path + tenant exact cosine fallback)
                if (queryVector != null) {
                    int candidateK = Math.min(100, Math.max(limit * 4, 32));
                    double minScore = MemorySearchRanker.MIN_VECTOR_SCORE;

                    var vecEntities = Neo4jVectorQueryHelper.queryVectorEntities(
                            tx, uid, aid, queryVector, candidateK, channelLimit, minScore);
                    entityRanker.addChannel(
                            vecEntities.stream()
                                    .map(h -> new MemorySearchRanker.RankedItem<>(
                                            h.id(), h.value(), h.value().updatedAt(), h.score()))
                                    .toList(),
                            W_ENTITY_VECTOR);

                    var vecEdges = Neo4jVectorQueryHelper.queryVectorEdges(
                            tx, uid, aid, queryVector, candidateK, channelLimit, minScore,
                            request.includeExpired(), timeFromIso, timeToIso);
                    edgeRanker.addChannel(
                            vecEdges.stream()
                                    .map(h -> new MemorySearchRanker.RankedItem<>(
                                            h.id(), h.value(), edgeTimestamp(h.value()), h.score()))
                                    .toList(),
                            W_EDGE_VECTOR);

                    var vecEpisodes = Neo4jVectorQueryHelper.queryVectorEpisodes(
                            tx, uid, aid, queryVector, candidateK, channelLimit, minScore,
                            timeFromIso, timeToIso);
                    episodeRanker.addChannel(
                            vecEpisodes.stream()
                                    .map(h -> new MemorySearchRanker.RankedItem<>(
                                            h.id(), h.value(), h.value().endedAt(), h.score()))
                                    .toList(),
                            W_EPISODE_VECTOR);
                }

                // 3. Direct edge fact/predicate lexical match
                if (!lookupTerms.isEmpty()) {
                    Map<String, Object> edgeSearchParams = new LinkedHashMap<>();
                    edgeSearchParams.put("uid", uid);
                    edgeSearchParams.put("aid", aid);
                    edgeSearchParams.put("terms", lookupTerms);
                    edgeSearchParams.put("includeExpired", request.includeExpired());
                    edgeSearchParams.put("timeFrom", timeFromIso);
                    edgeSearchParams.put("timeTo", timeToIso);
                    edgeSearchParams.put("limit", channelLimit);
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
                    List<MemorySearchRanker.RankedItem<GraphEdge>> lexicalEdgeHits = new ArrayList<>(edgeRecs.size());
                    for (Record r : edgeRecs) {
                        GraphEdge ge = mapEdge(r);
                        lexicalEdgeHits.add(new MemorySearchRanker.RankedItem<>(
                                ge.id(), ge, edgeTimestamp(ge), 1.0));
                    }
                    edgeRanker.addChannel(lexicalEdgeHits, W_EDGE_LEXICAL);
                }

                // 4. Multi-hop graph traversal (1..3 hops) gated to top-ranked seed entities
                List<GraphEntity> seedEntities = entityRanker.top(Math.min(limit, 8));
                if (!seedEntities.isEmpty()) {
                    List<String> seedIds = seedEntities.stream().map(e -> e.id().toString()).toList();
                    String hopQuery = """
                            MATCH (seed:Entity {user_id: $uid, assistant_id: $aid})
                            WHERE seed.id IN $seedIds
                            MATCH p = (seed)-[rels:RELATES_TO*1..%d]-(other:Entity {user_id: $uid, assistant_id: $aid})
                            WHERE all(rel IN rels WHERE rel.user_id = $uid AND rel.assistant_id = $aid
                                AND ($includeExpired OR (rel.invalid_at IS NULL AND rel.expired_at IS NULL))
                                AND ($timeFrom IS NULL OR rel.valid_at >= $timeFrom)
                                AND ($timeTo IS NULL OR rel.valid_at <= $timeTo))
                            UNWIND range(0, size(rels) - 1) AS idx
                            WITH rels[idx] AS r, min(idx + 1) AS minHop
                            MATCH (s:Entity)-[r]->(o:Entity)
                            RETURN r, s, o, s.id AS srcId, s.name AS srcName, o.id AS dstId, o.name AS dstName, minHop
                            ORDER BY minHop ASC, r.created_at DESC
                            LIMIT $limit
                            """.formatted(request.hops());
                    Map<String, Object> hopParams = new LinkedHashMap<>();
                    hopParams.put("uid", uid);
                    hopParams.put("aid", aid);
                    hopParams.put("seedIds", seedIds);
                    hopParams.put("includeExpired", request.includeExpired());
                    hopParams.put("timeFrom", timeFromIso);
                    hopParams.put("timeTo", timeToIso);
                    hopParams.put("limit", channelLimit);

                    List<MemorySearchRanker.RankedItem<GraphEdge>> hopEdgeHits = new ArrayList<>();
                    List<MemorySearchRanker.RankedItem<GraphEntity>> hopEntityHits = new ArrayList<>();
                    for (Record r : tx.run(hopQuery, hopParams).list()) {
                        int minHop = Math.max(1, r.get("minHop").asInt(1));
                        double hopDecay = 1.0 / minHop;
                        GraphEdge edge = mapEdge(r);
                        hopEdgeHits.add(new MemorySearchRanker.RankedItem<>(
                                edge.id(), edge, edgeTimestamp(edge), hopDecay));
                        GraphEntity src = mapEntity(r.get("s"));
                        GraphEntity dst = mapEntity(r.get("o"));
                        hopEntityHits.add(new MemorySearchRanker.RankedItem<>(
                                src.id(), src, src.updatedAt(), hopDecay));
                        hopEntityHits.add(new MemorySearchRanker.RankedItem<>(
                                dst.id(), dst, dst.updatedAt(), hopDecay));
                    }
                    edgeRanker.addChannel(hopEdgeHits, W_EDGE_HOP);
                    entityRanker.addChannel(hopEntityHits, W_ENTITY_HOP);

                    // 5. Episodes linked to top seed entities via :MENTIONS
                    Map<String, Object> epMentionParams = new LinkedHashMap<>();
                    epMentionParams.put("uid", uid);
                    epMentionParams.put("aid", aid);
                    epMentionParams.put("seedIds", seedIds);
                    epMentionParams.put("timeFrom", timeFromIso);
                    epMentionParams.put("timeTo", timeToIso);
                    epMentionParams.put("limit", channelLimit);
                    List<Record> mentionedEps = tx.run("""
                            MATCH (ep:Episode {user_id: $uid, assistant_id: $aid})-[:MENTIONS]->(e:Entity)
                            WHERE e.id IN $seedIds
                              AND ($timeFrom IS NULL OR ep.ended_at >= $timeFrom)
                              AND ($timeTo IS NULL OR ep.started_at <= $timeTo)
                            WITH ep, count(DISTINCT e) AS matchedSeeds
                            OPTIONAL MATCH (ep)-[:MENTIONS]->(me:Entity)
                            RETURN ep, collect(DISTINCT me.name) AS mentioned, matchedSeeds
                            ORDER BY matchedSeeds DESC, ep.ended_at DESC
                            LIMIT $limit
                            """, epMentionParams).list();
                    List<MemorySearchRanker.RankedItem<GraphEpisode>> mentionEpHits = new ArrayList<>(mentionedEps.size());
                    for (Record r : mentionedEps) {
                        GraphEpisode ep = mapEpisode(r);
                        int matchedSeeds = Math.max(1, r.get("matchedSeeds").asInt(1));
                        mentionEpHits.add(new MemorySearchRanker.RankedItem<>(
                                ep.id(), ep, ep.endedAt(), Math.min(2.0, 0.8 + 0.2 * matchedSeeds)));
                    }
                    episodeRanker.addChannel(mentionEpHits, W_EPISODE_MENTIONS);
                }

                // 6. Episode lexical / timeline channel (answers "what did we discuss recently/yesterday?")
                Map<String, Object> epParams = new LinkedHashMap<>();
                epParams.put("uid", uid);
                epParams.put("aid", aid);
                epParams.put("terms", lookupTerms);
                epParams.put("timeFrom", timeFromIso);
                epParams.put("timeTo", timeToIso);
                epParams.put("limit", channelLimit);
                List<Record> epRecs;
                if (!lookupTerms.isEmpty()) {
                    epRecs = tx.run("""
                            MATCH (ep:Episode {user_id: $uid, assistant_id: $aid})
                            WHERE ($timeFrom IS NULL OR ep.ended_at >= $timeFrom)
                              AND ($timeTo IS NULL OR ep.started_at <= $timeTo)
                              AND any(term IN $terms WHERE
                                  toLower(ep.title) CONTAINS term
                                  OR toLower(ep.summary) CONTAINS term)
                            OPTIONAL MATCH (ep)-[:MENTIONS]->(me:Entity)
                            RETURN ep, collect(DISTINCT me.name) AS mentioned
                            ORDER BY ep.ended_at DESC
                            LIMIT $limit
                            """, epParams).list();
                } else {
                    epRecs = tx.run("""
                            MATCH (ep:Episode {user_id: $uid, assistant_id: $aid})
                            WHERE ($timeFrom IS NULL OR ep.ended_at >= $timeFrom)
                              AND ($timeTo IS NULL OR ep.started_at <= $timeTo)
                            OPTIONAL MATCH (ep)-[:MENTIONS]->(me:Entity)
                            RETURN ep, collect(DISTINCT me.name) AS mentioned
                            ORDER BY ep.ended_at DESC
                            LIMIT $limit
                            """, epParams).list();
                }
                List<MemorySearchRanker.RankedItem<GraphEpisode>> lexicalEpHits = new ArrayList<>(epRecs.size());
                for (Record r : epRecs) {
                    GraphEpisode ep = mapEpisode(r);
                    lexicalEpHits.add(new MemorySearchRanker.RankedItem<>(
                            ep.id(), ep, ep.endedAt(), 1.0));
                }
                episodeRanker.addChannel(lexicalEpHits, W_EPISODE_LEXICAL);

                List<GraphEntity> rankedEntities = entityRanker.top(limit);
                List<GraphEdge> rankedEdges = edgeRanker.top(limit);
                List<GraphEpisode> rankedEpisodes = pureTimelineBrowse
                        ? episodeRanker.topByRecency(limit)
                        : episodeRanker.top(limit);

                return new GraphSearchResult(rankedEntities, rankedEdges, rankedEpisodes);
            });
        }
    }

    private static Instant edgeTimestamp(GraphEdge edge) {
        if (edge.validAt() != null) {
            return edge.validAt();
        }
        return edge.createdAt();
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
        return Neo4jEntityMerger.mergeEntity(
                tx, uid, aid, name, entityType, aliases, identifiers, summary, embedding, nowIso);
    }

    private Neo4jEntityMerger.MergeOutcome executeEntityMerge(
            TransactionContext tx,
            String uid,
            String aid,
            GraphEntityMergeSpec spec,
            String nowIso) {
        return Neo4jEntityMerger.executeEntityMerge(tx, uid, aid, spec, nowIso);
    }

    private static boolean matchesForwardTerms(GraphEntity e, List<String> terms) {
        if (terms == null || terms.isEmpty()) {
            return false;
        }
        String summaryLower = e.summary() == null ? "" : e.summary().toLowerCase(Locale.ROOT);
        for (String term : terms) {
            if (e.normalizedName().contains(term) || summaryLower.contains(term)) {
                return true;
            }
            for (String alias : e.aliases()) {
                if (alias.toLowerCase(Locale.ROOT).contains(term)) {
                    return true;
                }
            }
            for (String idv : e.identifiers()) {
                if (idv.toLowerCase(Locale.ROOT).contains(term)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean matchesReverseMention(GraphEntity e, String normQuery) {
        if (containsMention(normQuery, e.normalizedName())) {
            return true;
        }
        for (String alias : e.aliases()) {
            if (containsMention(normQuery, alias)) {
                return true;
            }
        }
        for (String idv : e.identifiers()) {
            if (idv != null && idv.trim().length() >= 3 && containsMention(normQuery, idv)) {
                return true;
            }
        }
        return false;
    }

    private List<double[]> embedTexts(List<String> texts) {
        if (texts == null || texts.isEmpty()) {
            return List.of();
        }
        List<Optional<float[]>> raw = embeddingPort.embedBatch(texts);
        List<double[]> out = new ArrayList<>(texts.size());
        for (int i = 0; i < texts.size(); i++) {
            Optional<float[]> opt = i < raw.size() ? raw.get(i) : Optional.empty();
            out.add(toDoubleArray(opt));
        }
        return out;
    }

    private double[] embedText(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        return toDoubleArray(embeddingPort.embed(text));
    }

    private static double[] toDoubleArray(Optional<float[]> opt) {
        if (opt == null || opt.isEmpty()) {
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

    private Session openSession() {
        return driver.session(SessionConfig.forDatabase(database));
    }

    @Override
    public void close() {
        if (ownsDriver) {
            driver.close();
        }
    }
}
