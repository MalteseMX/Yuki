package app.maltese.yuki.memory;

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
import app.maltese.yuki.domain.memory.GraphUpsertResult;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.neo4j.driver.AuthTokens;
import org.neo4j.driver.Driver;
import org.neo4j.driver.GraphDatabase;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.neo4j.Neo4jContainer;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
class Neo4jMemoryGraphIntegrationTest {

    @Container
    static final Neo4jContainer NEO4J = new Neo4jContainer("neo4j:5.26-community")
            .withoutAuthentication();

    private static Driver driver;
    private static Neo4jMemoryGraphRepository repo;

    private static final EmbeddingPort DETERMINISTIC_EMBEDDING = text -> {
        String lower = text == null ? "" : text.toLowerCase();
        if (lower.contains("上海") || lower.contains("shanghai") || lower.contains("cn-east")) {
            return Optional.of(new float[]{1.0f, 0.0f, 0.0f, 0.0f});
        }
        if (lower.contains("tokyo") || lower.contains("东京")) {
            return Optional.of(new float[]{0.0f, 1.0f, 0.0f, 0.0f});
        }
        if (lower.contains("neo4j") || lower.contains("graph") || lower.contains("记忆")) {
            return Optional.of(new float[]{0.0f, 0.0f, 1.0f, 0.0f});
        }
        return Optional.of(new float[]{0.0f, 0.0f, 0.0f, 1.0f});
    };

    @BeforeAll
    static void startNeo4j() {
        driver = GraphDatabase.driver(NEO4J.getBoltUrl(), AuthTokens.none());
        repo = new Neo4jMemoryGraphRepository(
                driver,
                "neo4j",
                DETERMINISTIC_EMBEDDING,
                4,
                Clock.fixed(Instant.parse("2026-12-23T12:00:00Z"), ZoneOffset.UTC));
        repo.ensureSchema();
    }

    @AfterAll
    static void stopNeo4j() {
        if (driver != null) {
            driver.close();
        }
    }

    @Test
    void upsertsBitemporalFactsWithVectorSearchEpisodesAndAssistantIsolation() {
        UUID uid = UUID.randomUUID();
        UUID aid1 = UUID.randomUUID();
        UUID aid2 = UUID.randomUUID();
        UUID runId = UUID.randomUUID();

        // 1. Upsert fact with Chinese entity "上海" (no English alias passed -> matched cross-lingually via embedding vector kNN)
        GraphUpsertResult r1 = repo.upsertFacts(uid, aid1, List.of(
                new GraphFactUpsert(
                        "王明", "person", List.of(), List.of("emp-007"), "Backend lead",
                        "located_in",
                        "上海", "location", List.of(), List.of("cn-east-1"), "Primary office",
                        "王明常驻上海办公室",
                        Instant.parse("2026-01-01T00:00:00Z"),
                        List.of())),
                runId, 2, 105L);

        assertThat(r1.entities()).hasSize(2);
        assertThat(r1.edges()).hasSize(1);
        GraphEdge initialEdge = r1.edges().get(0);
        assertThat(initialEdge.sourceRunId()).isEqualTo(runId);
        assertThat(initialEdge.sourceEpoch()).isEqualTo(2);
        assertThat(initialEdge.sourceItemId()).isEqualTo(105L);
        assertThat(initialEdge.isActive()).isTrue();

        // Cross-language embedding query ("shanghai") finds Chinese entity "上海" and edge via HNSW vector kNN!
        GraphSearchResult vectorHit = repo.search(uid, aid1,
                new GraphSearchRequest("shanghai", List.of(), 1, false, null, null, 10));
        assertThat(vectorHit.entities()).extracting(GraphEntity::name).contains("上海", "王明");
        assertThat(vectorHit.edges()).extracting(GraphEdge::id).contains(initialEdge.id());

        // Strict assistant_id isolation: aid2 sees nothing
        GraphSearchResult isolated = repo.search(uid, aid2,
                new GraphSearchRequest("shanghai", List.of("上海"), 1, true, null, null, 10));
        assertThat(isolated.entities()).isEmpty();
        assertThat(isolated.edges()).isEmpty();

        // 2. Supersede edge (bitemporal soft invalidation)
        GraphUpsertResult r2 = repo.upsertFacts(uid, aid1, List.of(
                new GraphFactUpsert(
                        "王明", "person", List.of("Wang Ming"), List.of(), "",
                        "located_in",
                        "Tokyo", "location", List.of("东京"), List.of("ap-northeast-1"), "",
                        "王明已调往东京办公室",
                        Instant.parse("2026-12-01T00:00:00Z"),
                        List.of(initialEdge.id()))),
                runId, 2, 120L);
        assertThat(r2.invalidatedEdgeCount()).isEqualTo(1);
        GraphEdge newEdge = r2.edges().get(0);

        // Active-only search hides superseded edge; includeExpired=true reveals historical edge
        GraphSearchResult activeOnly = repo.search(uid, aid1,
                new GraphSearchRequest("", List.of("王明"), 1, false, null, null, 10));
        assertThat(activeOnly.edges()).extracting(GraphEdge::id).contains(newEdge.id()).doesNotContain(initialEdge.id());

        GraphSearchResult withHistory = repo.search(uid, aid1,
                new GraphSearchRequest("", List.of("王明"), 1, true, null, null, 10));
        assertThat(withHistory.edges()).extracting(GraphEdge::id).contains(newEdge.id(), initialEdge.id());

        // 3. Record two sequential episodes linked via :NEXT and :MENTIONS
        GraphEpisode ep1 = repo.recordEpisode(uid, aid1, new GraphEpisodeRecordRequest(
                "上海集群排错",
                "定位到 cn-east-1 网关 502 超时并扩容",
                List.of("上海", "王明"),
                Instant.parse("2026-12-20T10:00:00Z"),
                Instant.parse("2026-12-20T11:00:00Z"),
                2, 100L, 118L, 10L, 15L, List.of(runId.toString())));
        GraphEpisode ep2 = repo.recordEpisode(uid, aid1, new GraphEpisodeRecordRequest(
                "长期记忆图谱架构",
                "退役 ES，改用 Neo4j 时序图谱与 PG 上下文回表",
                List.of("Yuki"),
                Instant.parse("2026-12-23T10:00:00Z"),
                Instant.parse("2026-12-23T12:00:00Z"),
                2, 119L, 140L, 16L, 22L, List.of(runId.toString())));

        // Recent timeline query (empty query + timeRange) returns latest episodes in reverse chronological order
        GraphSearchResult recentTimeline = repo.search(uid, aid1,
                new GraphSearchRequest("", List.of(), 1, false,
                        Instant.parse("2026-12-19T00:00:00Z"),
                        Instant.parse("2026-12-24T00:00:00Z"), 10));
        assertThat(recentTimeline.episodes()).extracting(GraphEpisode::id).containsExactly(ep2.id(), ep1.id());
        assertThat(recentTimeline.episodes().get(1).startItemId()).isEqualTo(100L);
        assertThat(recentTimeline.episodes().get(1).endItemId()).isEqualTo(118L);

        // 4. Merge duplicate entity ("Shanghai City" -> "上海")
        repo.upsertFacts(uid, aid1, List.of(
                new GraphFactUpsert(
                        "Shanghai City", "location", List.of(), List.of("021"), "",
                        "hosts",
                        "Gateway-A", "service", List.of(), List.of(), "",
                        "Shanghai City hosts Gateway-A",
                        null, List.of())),
                runId, 2, 130L);

        GraphInvalidateResult mergeRes = repo.invalidate(uid, aid1, new GraphInvalidateRequest(
                List.of(), List.of(),
                new GraphEntityMergeSpec("上海", List.of("Shanghai City")),
                "deduplicate city entity"));
        assertThat(mergeRes.mergedEntityCount()).isEqualTo(1);

        // After merge, querying "上海" traverses to Gateway-A and retains identifier "021"
        GraphSearchResult mergedSearch = repo.search(uid, aid1,
                new GraphSearchRequest("", List.of("上海"), 1, false, null, null, 10));
        assertThat(mergedSearch.entities()).anyMatch(e -> "上海".equals(e.name()) && e.identifiers().contains("021"));
        assertThat(mergedSearch.edges()).anyMatch(e -> "Gateway-A".equals(e.targetEntityName()));
    }

    @Test
    void filtersOrthogonalVectorNoiseAndMaintainsRecallUnderMultiTenantHnswSaturation() {
        UUID uid = UUID.randomUUID();
        UUID targetAid = UUID.randomUUID();
        UUID runId = UUID.randomUUID();

        // Seed target assistant with 1 semantically matching entity/edge ("上海集群", zero English text -> pure vector match)
        // and 1 orthogonal unrelated entity/edge ("无关文档")
        GraphUpsertResult targetUpsert = repo.upsertFacts(uid, targetAid, List.of(
                new GraphFactUpsert(
                        "李雷", "person", List.of(), List.of(), "运维负责人",
                        "manages",
                        "上海集群", "location", List.of(), List.of("node-09"), "主核心机房",
                        "李雷负责维护上海集群",
                        Instant.parse("2026-12-20T00:00:00Z"),
                        List.of()),
                new GraphFactUpsert(
                        "无关文档", "artifact", List.of(), List.of(), "杂记",
                        "mentions",
                        "咖啡豆", "concept", List.of(), List.of(), "烘焙笔记",
                        "无关文档记录了咖啡豆烘焙温度",
                        Instant.parse("2026-12-22T00:00:00Z"),
                        List.of())),
                runId, 1, 10L);
        GraphEdge targetShanghaiEdge = targetUpsert.edges().get(0);
        GraphEdge unrelatedEdge = targetUpsert.edges().get(1);

        // Saturate global HNSW index with 300 identical-vector distractor entities & edges from other assistants (> MAX_HNSW_EXPANDED_K=256)
        try (var session = driver.session()) {
            session.executeWrite(tx -> {
                tx.run("""
                        UNWIND range(1, 300) AS idx
                        CREATE (s:Entity {
                          id: randomUUID(),
                          user_id: 'other-user',
                          assistant_id: 'other-aid-' + toString(idx % 50),
                          name: 'DistractorSrc-' + toString(idx),
                          normalized_name: 'distractorsrc-' + toString(idx),
                          entity_type: 'concept',
                          aliases: [],
                          identifiers: [],
                          summary: 'Shanghai distractor',
                          embedding: [1.0, 0.0, 0.0, 0.0],
                          created_at: '2026-12-23T11:00:00.000Z',
                          updated_at: '2026-12-23T11:00:00.000Z'
                        })
                        CREATE (o:Entity {
                          id: randomUUID(),
                          user_id: 'other-user',
                          assistant_id: 'other-aid-' + toString(idx % 50),
                          name: 'DistractorDst-' + toString(idx),
                          normalized_name: 'distractordst-' + toString(idx),
                          entity_type: 'location',
                          aliases: [],
                          identifiers: [],
                          summary: 'Shanghai distractor target',
                          embedding: [1.0, 0.0, 0.0, 0.0],
                          created_at: '2026-12-23T11:00:00.000Z',
                          updated_at: '2026-12-23T11:00:00.000Z'
                        })
                        CREATE (s)-[r:RELATES_TO {
                          id: randomUUID(),
                          user_id: 'other-user',
                          assistant_id: 'other-aid-' + toString(idx % 50),
                          predicate: 'located_in',
                          fact: 'Distractor shanghai fact ' + toString(idx),
                          embedding: [1.0, 0.0, 0.0, 0.0],
                          valid_at: '2026-12-23T11:00:00.000Z',
                          invalid_at: null,
                          created_at: '2026-12-23T11:00:00.000Z',
                          expired_at: null,
                          invalidation_reason: '',
                          source_run_id: '',
                          source_epoch: 1,
                          source_item_id: idx
                        }]->(o)
                        """).consume();
                return null;
            });
        }

        // Cross-lingual query ("cn-east" -> vector [1,0,0,0], no lexical match on "上海集群" name or "李雷负责维护上海集群" fact)
        // Must still recall target assistant's entity & edge despite 300+ global HNSW distractors, AND exclude orthogonal unrelated edge!
        GraphSearchResult result = repo.search(uid, targetAid,
                new GraphSearchRequest("shanghai", List.of(), 1, false, null, null, 10));

        assertThat(result.entities())
                .extracting(GraphEntity::name)
                .contains("上海集群")
                .doesNotContain("无关文档", "咖啡豆");
        assertThat(result.edges())
                .extracting(GraphEdge::id)
                .contains(targetShanghaiEdge.id())
                .doesNotContain(unrelatedEdge.id());
    }

    @Test
    void deduplicatesFactsEmbedsEpisodeEntitiesRecomputesMergedEmbeddingAndMatchesCjkSentenceMentions() {
        UUID uid = UUID.randomUUID();
        UUID aid = UUID.randomUUID();
        UUID runId = UUID.randomUUID();

        // 1. Duplicate fact upsert should update in place rather than creating duplicate active edges
        GraphFactUpsert fact = new GraphFactUpsert(
                "张三", "person", List.of(), List.of(), "架构师",
                "works_on",
                "Go", "tool", List.of(), List.of(), "Programming language",
                "张三负责 Go 服务开发",
                Instant.parse("2026-12-20T00:00:00Z"),
                List.of());
        GraphUpsertResult first = repo.upsertFacts(uid, aid, List.of(fact), runId, 1, 10L);
        GraphUpsertResult second = repo.upsertFacts(uid, aid, List.of(fact), runId, 1, 15L);
        assertThat(second.edges().get(0).id()).isEqualTo(first.edges().get(0).id());
        assertThat(second.edges().get(0).sourceItemId()).isEqualTo(15L);

        // 2. Bidirectional CJK sentence mention finds "张三" without spaces; ASCII boundary blocks "go" inside "google"
        GraphSearchResult cjkMention = repo.search(uid, aid,
                new GraphSearchRequest("请问张三最近在做什么", List.of(), 1, false, null, null, 10));
        assertThat(cjkMention.entities()).extracting(GraphEntity::name).contains("张三");

        assertThat(Neo4jMemoryMapper.containsMention("using google cloud", "go")).isFalse();
        assertThat(Neo4jMemoryMapper.containsMention("using go runtime", "go")).isTrue();
        assertThat(Neo4jMemoryMapper.containsMention("部署到cn-east-1集群", "cn-east-1")).isTrue();

        // 3. Episode creates mentioned entity with embedding & exposes findLatestEpisodeEndItemId
        repo.recordEpisode(uid, aid, new GraphEpisodeRecordRequest(
                "东京节点规划",
                "讨论新建日本节点",
                List.of("东京机房"),
                Instant.parse("2026-12-21T00:00:00Z"),
                Instant.parse("2026-12-21T01:00:00Z"),
                1, 10L, 42L, 1L, 5L, List.of(runId.toString())));
        assertThat(repo.findLatestEpisodeEndItemId(uid, aid, 1)).contains(42L);
        // "tokyo" embeds to [0,1,0,0] matching "东京机房" created solely by recordEpisode
        GraphSearchResult episodeEntityVec = repo.search(uid, aid,
                new GraphSearchRequest("tokyo", List.of(), 1, false, null, null, 10));
        assertThat(episodeEntityVec.entities()).extracting(GraphEntity::name).contains("东京机房");

        // 4. Entity merge recomputes keep entity embedding (now searchable via merged alias vector)
        repo.upsertFacts(uid, aid, List.of(
                new GraphFactUpsert(
                        "主节点", "location", List.of(), List.of(), "核心节点",
                        "owned_by",
                        "张三", "person", List.of(), List.of(), "",
                        "主节点归张三负责",
                        null, List.of()),
                new GraphFactUpsert(
                        "上海节点", "location", List.of(), List.of(), "",
                        "owned_by",
                        "张三", "person", List.of(), List.of(), "",
                        "主节点归张三负责",
                        null, List.of())),
                runId, 1, 50L);
        GraphInvalidateResult merged = repo.invalidate(uid, aid, new GraphInvalidateRequest(
                List.of(), List.of(),
                new GraphEntityMergeSpec("主节点", List.of("上海节点")),
                "merge duplicate node"));
        assertThat(merged.mergedEntityCount()).isEqualTo(1);
        // After merge, "主节点" gained alias "上海节点" and recomputed embedding -> matches "shanghai" vector!
        GraphSearchResult postMergeVec = repo.search(uid, aid,
                new GraphSearchRequest("shanghai", List.of(), 1, false, null, null, 10));
        assertThat(postMergeVec.entities()).extracting(GraphEntity::name).contains("主节点");
    }
}
