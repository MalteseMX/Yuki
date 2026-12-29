package app.maltese.yuki.domain.settings;

import app.maltese.yuki.domain.shared.PlatformLimits;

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
        String compactModel,
        String compactReasoningEffort,
        String embeddingModel,
        int maxInputTokens,
        int maxOutputTokens,
        double compactRatio,
        int softStepWarn,
        int hardStepGrace,
        int coalesceMs
) {

    public static final SystemSettings DEFAULTS = new SystemSettings(
            "gpt-6.3-astra",
            "medium",
            "gpt-6-luna",
            "low",
            "gpt-6-luna",
            "low",
            "text-embedding-3-small",
            PlatformLimits.DEFAULT_MAX_INPUT_TOKENS,
            PlatformLimits.DEFAULT_MAX_OUTPUT_TOKENS,
            PlatformLimits.DEFAULT_COMPACT_RATIO,
            PlatformLimits.DEFAULT_SOFT_STEP_WARN,
            PlatformLimits.DEFAULT_HARD_STEP_GRACE,
            PlatformLimits.DEFAULT_COALESCE_MS);

    public Map<String, Object> toMap() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("defaultModel", defaultModel);
        map.put("defaultReasoningEffort", defaultReasoningEffort);
        map.put("reviewerModel", reviewerModel);
        map.put("reviewerReasoningEffort", reviewerReasoningEffort);
        map.put("compactModel", compactModel);
        map.put("compactReasoningEffort", compactReasoningEffort);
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
