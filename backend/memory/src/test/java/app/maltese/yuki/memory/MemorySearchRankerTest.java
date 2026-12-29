package app.maltese.yuki.memory;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class MemorySearchRankerTest {

    @Test
    void fusesMultipleChannelsWithRrfSoMultiChannelHitOutranksSingleChannel() {
        Instant now = Instant.parse("2026-12-29T12:00:00Z");
        MemorySearchRanker<String> ranker = new MemorySearchRanker<>(now);

        UUID onlyLexical = UUID.randomUUID();
        UUID bothChannels = UUID.randomUUID();
        UUID onlyVector = UUID.randomUUID();

        // Lexical puts onlyLexical #1 and bothChannels #2
        ranker.addChannel(List.of(
                new MemorySearchRanker.RankedItem<>(onlyLexical, "only-lexical", now, 1.0),
                new MemorySearchRanker.RankedItem<>(bothChannels, "both", now, 1.0)), 1.6);

        // Vector puts onlyVector #1 and bothChannels #2
        ranker.addChannel(List.of(
                new MemorySearchRanker.RankedItem<>(onlyVector, "only-vector", now, 0.95),
                new MemorySearchRanker.RankedItem<>(bothChannels, "both", now, 0.90)), 1.3);

        List<String> top = ranker.top(3);
        assertThat(top.get(0)).isEqualTo("both");
        assertThat(top).containsExactly("both", "only-lexical", "only-vector");
    }

    @Test
    void breaksTiesByRecencyWithoutLettingRecentWeakNoiseBeatRelevantOlderFact() {
        Instant now = Instant.parse("2026-12-29T12:00:00Z");
        Instant oneYearAgo = Instant.parse("2025-12-29T12:00:00Z");
        Instant yesterday = Instant.parse("2026-12-28T12:00:00Z");

        MemorySearchRanker<String> ranker = new MemorySearchRanker<>(now);
        UUID relevantOld = UUID.randomUUID();
        UUID tieOld = UUID.randomUUID();
        UUID tieFresh = UUID.randomUUID();

        // Multi-channel older fact vs single-channel fresh tie-breakers
        ranker.addChannel(List.of(
                new MemorySearchRanker.RankedItem<>(relevantOld, "relevant-old", oneYearAgo, 1.0)), 1.6);
        ranker.addChannel(List.of(
                new MemorySearchRanker.RankedItem<>(relevantOld, "relevant-old", oneYearAgo, 0.95)), 1.3);

        // Exact tie in channel rank/weight, differing only in recency
        ranker.addChannel(List.of(
                new MemorySearchRanker.RankedItem<>(tieOld, "tie-old", oneYearAgo, 1.0)), 1.0);
        ranker.addChannel(List.of(
                new MemorySearchRanker.RankedItem<>(tieFresh, "tie-fresh", yesterday, 1.0)), 1.0);

        List<String> top = ranker.top(3);
        assertThat(top).containsExactly("relevant-old", "tie-fresh", "tie-old");
    }

    @Test
    void topByRecencyPreservesPureChronologicalOrder() {
        Instant now = Instant.parse("2026-12-29T12:00:00Z");
        MemorySearchRanker<String> ranker = new MemorySearchRanker<>(now);
        UUID older = UUID.randomUUID();
        UUID newer = UUID.randomUUID();

        ranker.addChannel(List.of(
                new MemorySearchRanker.RankedItem<>(older, "older", Instant.parse("2026-12-20T10:00:00Z"), 1.0),
                new MemorySearchRanker.RankedItem<>(newer, "newer", Instant.parse("2026-12-28T10:00:00Z"), 1.0)), 1.0);

        assertThat(ranker.topByRecency(2)).containsExactly("newer", "older");
    }
}
