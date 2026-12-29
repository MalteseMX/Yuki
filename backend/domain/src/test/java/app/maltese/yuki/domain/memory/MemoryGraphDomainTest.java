package app.maltese.yuki.domain.memory;

import app.maltese.yuki.domain.agent.ContextGrepRequest;
import app.maltese.yuki.domain.agent.ContextHistoryPage;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MemoryGraphDomainTest {

    @Test
    void graphRecordsValidateAndNormalizeInputs() {
        Instant now = Instant.now();
        UUID userId = UUID.randomUUID();
        UUID assistantId = UUID.randomUUID();
        UUID shanghaiId = UUID.randomUUID();
        UUID aliceId = UUID.randomUUID();

        GraphEntity entity = new GraphEntity(
                shanghaiId, userId, assistantId, "上海", null, null,
                List.of("Shanghai", "SH"), List.of("cn-east"),
                "Primary city", now, null);
        assertThat(entity.normalizedName()).isEqualTo("上海");
        assertThat(entity.entityType()).isEqualTo("concept");
        assertThat(entity.updatedAt()).isEqualTo(now);

        GraphEdge activeEdge = new GraphEdge(
                UUID.randomUUID(), userId, assistantId, shanghaiId, "上海", aliceId, "Alice",
                "lives_in", "Alice lives in Shanghai", null, null, now, null, null,
                UUID.randomUUID(), 2, 100L);
        assertThat(activeEdge.isActive()).isTrue();
        assertThat(activeEdge.validAt()).isEqualTo(now);

        GraphEdge expiredEdge = new GraphEdge(
                UUID.randomUUID(), userId, assistantId, shanghaiId, "上海", aliceId, "Alice",
                "lives_in", "Alice lived in Shanghai", now.minusSeconds(60), now, now.minusSeconds(60), now,
                "Moved to Tokyo", null, null, null);
        assertThat(expiredEdge.isActive()).isFalse();

        GraphSearchRequest clamped = new GraphSearchRequest(
                "  Shanghai  ", List.of("上海", " ", "上海"), 99, false, null, null, 200);
        assertThat(clamped.query()).isEqualTo("Shanghai");
        assertThat(clamped.entityNames()).containsExactly("上海");
        assertThat(clamped.hops()).isEqualTo(3);
        assertThat(clamped.limit()).isEqualTo(50);

        ContextGrepRequest grep = new ContextGrepRequest(
                List.of("上海", "shanghai", " ", "shanghai"), false, " run_code ", 2, 10L, 50L, 999);
        assertThat(grep.patterns()).containsExactly("上海", "shanghai");
        assertThat(grep.toolName()).isEqualTo("run_code");
        assertThat(grep.limit()).isEqualTo(50);
        assertThat(ContextHistoryPage.empty().hasMore()).isFalse();

        assertThatThrownBy(() -> new GraphFactUpsert(
                "", "person", null, null, null, "knows", "Bob", "person", null, null, null, "fact", null, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void noopMemoryGraphPortReportsDisabledAndReturnsEmptyResults() {
        MemoryGraphPort noop = MemoryGraphPort.noop();
        UUID userId = UUID.randomUUID();
        UUID assistantId = UUID.randomUUID();

        assertThat(noop.isEnabled()).isFalse();
        assertThat(noop.search(userId, assistantId, new GraphSearchRequest("query", null, 1, false, null, null, 5))
                .entities()).isEmpty();
        assertThat(noop.upsertFacts(userId, assistantId, List.of(), null, 1, 1L).edges()).isEmpty();
        assertThat(noop.invalidate(userId, assistantId, new GraphInvalidateRequest(null, null, null, ""))
                .invalidatedEdgeCount()).isZero();
        GraphEpisode episode = noop.recordEpisode(userId, assistantId, new GraphEpisodeRecordRequest(
                "Topic", "Summary", List.of("Yuki"), null, null, 1, 1L, 5L, 1L, 3L, List.of()));
        assertThat(episode.title()).isEqualTo("Topic");
    }
}
