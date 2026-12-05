package app.maltese.yuki.domain.shared;

/**
 * Platform invariants for context budgeting, synchronous compaction, and soft step warnings.
 */
public final class PlatformLimits {

    public static final int DEFAULT_MAX_INPUT_TOKENS = 1_000_000;
    public static final int DEFAULT_MAX_OUTPUT_TOKENS = 128_000;
    public static final double DEFAULT_COMPACT_RATIO = 0.80;
    public static final int DEFAULT_SOFT_STEP_WARN = 500;
    public static final int DEFAULT_HARD_STEP_GRACE = 50;
    public static final int MAX_DELEGATION_DEPTH = 2;

    private PlatformLimits() {
    }

    public static int compactThresholdTokens(int maxInputTokens, double compactRatio) {
        int effectiveMax = maxInputTokens > 0 ? maxInputTokens : DEFAULT_MAX_INPUT_TOKENS;
        double effectiveRatio = (compactRatio > 0 && compactRatio <= 0.95)
                ? compactRatio
                : DEFAULT_COMPACT_RATIO;
        return (int) (effectiveMax * effectiveRatio);
    }

    public static boolean shouldCompact(int estimatedTokens, int maxInputTokens, double compactRatio) {
        return estimatedTokens >= compactThresholdTokens(maxInputTokens, compactRatio);
    }
}
