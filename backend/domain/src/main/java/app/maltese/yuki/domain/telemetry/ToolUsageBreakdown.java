package app.maltese.yuki.domain.telemetry;

/**
 * Per-tool execution volume, error/security outcomes, and latency profile.
 */
public record ToolUsageBreakdown(
        String toolName,
        long callCount,
        long failedCount,
        long blockedCount,
        long escalatedCount,
        double avgDurationMs,
        double p95DurationMs
) {
    public ToolUsageBreakdown {
        toolName = (toolName == null || toolName.isBlank()) ? "unknown" : toolName;
        callCount = Math.max(0L, callCount);
        failedCount = Math.max(0L, failedCount);
        blockedCount = Math.max(0L, blockedCount);
        escalatedCount = Math.max(0L, escalatedCount);
        avgDurationMs = Double.isFinite(avgDurationMs) ? Math.max(0.0, avgDurationMs) : 0.0;
        p95DurationMs = Double.isFinite(p95DurationMs) ? Math.max(0.0, p95DurationMs) : 0.0;
    }
}
