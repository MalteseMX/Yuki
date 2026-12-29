package app.maltese.yuki.domain.telemetry;

import java.util.List;

/**
 * Aggregated tool security review funnel counts and most frequently triggered AVC rules.
 */
public record ReviewFunnelSummary(
        long allowed,
        long denied,
        long escalated,
        long failClosed,
        long skipped,
        List<AvcRuleHit> topAvcRules
) {
    public record AvcRuleHit(String rule, long count) {
        public AvcRuleHit {
            rule = (rule == null || rule.isBlank()) ? "unnamed_rule" : rule;
            count = Math.max(0L, count);
        }
    }

    public static final ReviewFunnelSummary ZERO =
            new ReviewFunnelSummary(0L, 0L, 0L, 0L, 0L, List.of());

    public ReviewFunnelSummary {
        allowed = Math.max(0L, allowed);
        denied = Math.max(0L, denied);
        escalated = Math.max(0L, escalated);
        failClosed = Math.max(0L, failClosed);
        skipped = Math.max(0L, skipped);
        topAvcRules = topAvcRules == null ? List.of() : List.copyOf(topAvcRules);
    }
}
