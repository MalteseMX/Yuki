package app.maltese.yuki.memory;

import app.maltese.yuki.domain.memory.MemorySearchHit;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Deterministic Reciprocal Rank Fusion ({@code score = sum(1 / (k + rank))}, default {@code k = 60})
 * combining BM25 lexical hits and kNN semantic vector hits across memory tiers.
 */
public final class RrfRanker {

    public static final int DEFAULT_K = 60;

    private RrfRanker() {
    }

    public static List<MemorySearchHit> fuse(List<List<MemorySearchHit>> rankedLists, int topK) {
        return fuse(rankedLists, topK, DEFAULT_K);
    }

    public static List<MemorySearchHit> fuse(List<List<MemorySearchHit>> rankedLists, int topK, int k) {
        if (rankedLists == null || rankedLists.isEmpty() || topK <= 0) {
            return List.of();
        }
        int effectiveK = Math.max(1, k);
        Map<String, Double> scoreByKey = new LinkedHashMap<>();
        Map<String, MemorySearchHit> sampleByKey = new LinkedHashMap<>();

        for (List<MemorySearchHit> list : rankedLists) {
            if (list == null || list.isEmpty()) {
                continue;
            }
            for (int i = 0; i < list.size(); i++) {
                MemorySearchHit hit = list.get(i);
                String key = hit.source() + ":" + hit.id();
                double contribution = 1.0 / (effectiveK + (i + 1));
                scoreByKey.merge(key, contribution, Double::sum);
                sampleByKey.putIfAbsent(key, hit);
            }
        }

        List<MemorySearchHit> fused = new ArrayList<>(scoreByKey.size());
        for (Map.Entry<String, Double> entry : scoreByKey.entrySet()) {
            MemorySearchHit base = sampleByKey.get(entry.getKey());
            fused.add(new MemorySearchHit(
                    base.source(),
                    base.id(),
                    entry.getValue(),
                    base.title(),
                    base.content(),
                    base.tags(),
                    base.epoch(),
                    base.createdAt()));
        }

        fused.sort(Comparator.comparingDouble(MemorySearchHit::score).reversed()
                .thenComparing(MemorySearchHit::source)
                .thenComparing(MemorySearchHit::id));

        return fused.size() <= topK ? List.copyOf(fused) : List.copyOf(fused.subList(0, topK));
    }
}
