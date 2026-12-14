package app.maltese.yuki.domain.settings;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Strongly-typed view of global runtime settings stored in {@code system_settings}.
 */
public record SystemSettings(
        String defaultModel,
        String defaultReasoningEffort,
        String reviewerModel,
        String reviewerReasoningEffort,
        String curatorModel,
        String curatorReasoningEffort,
        String compactModel,
        String compactReasoningEffort,
        String summaryModel,
        String summaryReasoningEffort,
        String embeddingModel,
        int maxInputTokens,
        int maxOutputTokens,
        double compactRatio,
        int softStepWarn,
        int hardStepGrace,
        int coalesceMs
) {

    public static final SystemSettings DEFAULTS = new SystemSettings(
            "gpt-5.4",
            "medium",
            "gpt-4.1-mini",
            "low",
            "gpt-4.1-mini",
            "low",
            "gpt-4.1-mini",
            "low",
            "gpt-4.1-mini",
            "low",
            "text-embedding-3-small",
            272_000,
            128_000,
            0.8,
            500,
            50,
            800);

    public Map<String, Object> toMap() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("defaultModel", defaultModel);
        map.put("defaultReasoningEffort", defaultReasoningEffort);
        map.put("reviewerModel", reviewerModel);
        map.put("reviewerReasoningEffort", reviewerReasoningEffort);
        map.put("curatorModel", curatorModel);
        map.put("curatorReasoningEffort", curatorReasoningEffort);
        map.put("compactModel", compactModel);
        map.put("compactReasoningEffort", compactReasoningEffort);
        map.put("summaryModel", summaryModel);
        map.put("summaryReasoningEffort", summaryReasoningEffort);
        map.put("embeddingModel", embeddingModel);
        map.put("maxInputTokens", maxInputTokens);
        map.put("maxOutputTokens", maxOutputTokens);
        map.put("compactRatio", compactRatio);
        map.put("softStepWarn", softStepWarn);
        map.put("hardStepGrace", hardStepGrace);
        map.put("coalesceMs", coalesceMs);
        return map;
    }
}
