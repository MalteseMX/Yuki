package app.maltese.yuki.domain.telemetry;

/**
 * Latency distribution percentiles in milliseconds.
 */
public record LatencyPercentiles(
        double p50Ms,
        double p95Ms,
        double p99Ms
) {
    public static final LatencyPercentiles ZERO = new LatencyPercentiles(0.0, 0.0, 0.0);

    public LatencyPercentiles {
        p50Ms = Double.isFinite(p50Ms) ? Math.max(0.0, p50Ms) : 0.0;
        p95Ms = Double.isFinite(p95Ms) ? Math.max(0.0, p95Ms) : 0.0;
        p99Ms = Double.isFinite(p99Ms) ? Math.max(0.0, p99Ms) : 0.0;
    }
}
