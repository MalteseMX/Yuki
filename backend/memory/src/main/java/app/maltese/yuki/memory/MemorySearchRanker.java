package app.maltese.yuki.memory;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Multi-signal Reciprocal Rank Fusion (RRF) ranker with bounded exponential recency boost
 * for {@link Neo4jMemoryGraphRepository}.
 *
 * <p>Replaces insertion-order {@code LinkedHashMap} truncation with principled cross-channel
 * ranking across lexical exact/substring matches, HNSW/exact vector similarity hits, and
 * hop-discounted graph traversals.
 */
final class MemorySearchRanker<T> {

    static final double RRF_K = 60.0;
    static final double DEFAULT_RECENCY_HALF_LIFE_DAYS = 30.0;
    /**
     * Gentle bounded recency bonus (~1/3 of a single top-rank RRF term at age 0) so high-relevance
     * older facts always beat weakly relevant recent noise, while fresher items win ties.
     */
    static final double DEFAULT_RECENCY_WEIGHT = 0.005;

    /**
     * Minimum Neo4j cosine similarity score ({@code (1 + cos) / 2} in {@code [0, 1]}).
     * Orthogonal unrelated vectors score {@code 0.50}; {@code 0.62} corresponds to raw cosine
     * {@code >= 0.24}, filtering orthogonal noise while preserving cross-lingual semantic matches.
     */
    static final double MIN_VECTOR_SCORE = 0.62;

    record RankedItem<T>(UUID id, T value, Instant timestamp, double channelWeight) {
    }

    private static final class Accumulator<T> {
        final T value;
        final Instant timestamp;
        double score;

        Accumulator(T value, Instant timestamp) {
            this.value = value;
            this.timestamp = timestamp;
        }
    }

    private final Instant now;
    private final double recencyWeight;
    private final double halfLifeDays;
    private final Map<UUID, Accumulator<T>> items = new LinkedHashMap<>();

    MemorySearchRanker(Instant now) {
        this(now, DEFAULT_RECENCY_WEIGHT, DEFAULT_RECENCY_HALF_LIFE_DAYS);
    }

    MemorySearchRanker(Instant now, double recencyWeight, double halfLifeDays) {
        this.now = now == null ? Instant.now() : now;
        this.recencyWeight = Math.max(0.0, recencyWeight);
        this.halfLifeDays = Math.max(1.0, halfLifeDays);
    }

    /**
     * Adds an ordered channel result list into the RRF accumulator using {@code baseWeight}.
     */
    void addChannel(List<RankedItem<T>> channelItems, double baseWeight) {
        if (channelItems == null || channelItems.isEmpty() || baseWeight <= 0.0) {
            return;
        }
        int rank = 1;
        for (RankedItem<T> item : channelItems) {
            if (item == null || item.id() == null || item.value() == null) {
                continue;
            }
            Accumulator<T> acc = items.computeIfAbsent(
                    item.id(), k -> new Accumulator<>(item.value(), item.timestamp()));
            double effectiveWeight = baseWeight * Math.max(0.05, item.channelWeight());
            acc.score += effectiveWeight / (RRF_K + rank);
            rank++;
        }
    }

    /**
     * Returns up to {@code limit} items sorted by fused RRF + recency score descending.
     */
    List<T> top(int limit) {
        if (items.isEmpty() || limit <= 0) {
            return List.of();
        }
        List<Map.Entry<UUID, Double>> scored = new ArrayList<>(items.size());
        for (Map.Entry<UUID, Accumulator<T>> entry : items.entrySet()) {
            Accumulator<T> acc = entry.getValue();
            double total = acc.score + recencyBonus(acc.timestamp);
            scored.add(Map.entry(entry.getKey(), total));
        }
        scored.sort(Comparator.<Map.Entry<UUID, Double>>comparingDouble(Map.Entry::getValue).reversed());

        int cap = Math.min(limit, scored.size());
        List<T> result = new ArrayList<>(cap);
        for (int i = 0; i < cap; i++) {
            result.add(items.get(scored.get(i).getKey()).value);
        }
        return List.copyOf(result);
    }

    /**
     * Returns up to {@code limit} items ordered purely by timestamp descending (for pure timeline browse).
     */
    List<T> topByRecency(int limit) {
        if (items.isEmpty() || limit <= 0) {
            return List.of();
        }
        return items.values().stream()
                .sorted(Comparator.comparing(
                        (Accumulator<T> a) -> a.timestamp == null ? Instant.EPOCH : a.timestamp,
                        Comparator.reverseOrder()))
                .limit(limit)
                .map(a -> a.value)
                .toList();
    }

    int size() {
        return items.size();
    }

    private double recencyBonus(Instant timestamp) {
        if (recencyWeight <= 0.0 || timestamp == null || timestamp.equals(Instant.EPOCH)) {
            return 0.0;
        }
        long ageSeconds = Math.max(0L, Duration.between(timestamp, now).toSeconds());
        double ageDays = ageSeconds / 86_400.0;
        return recencyWeight * Math.exp(-Math.log(2.0) * ageDays / halfLifeDays);
    }
}
