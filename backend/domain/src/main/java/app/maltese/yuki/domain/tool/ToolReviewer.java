package app.maltese.yuki.domain.tool;

import app.maltese.yuki.domain.shared.DomainPreconditions;

/**
 * Dynamic LLM safety reviewer implemented by {@code agent} and invoked by {@code execution}
 * on high-risk or policy-escalated tool calls (fail-closed).
 */
public interface ToolReviewer {

    record ReviewDecision(
            ReviewDecisionType decision,
            String reason,
            RiskLevel riskLevel,
            String userSummary
    ) {
        public ReviewDecision {
            DomainPreconditions.requireNonNull(decision, "decision");
            reason = reason == null ? "" : reason;
            riskLevel = riskLevel == null ? RiskLevel.HIGH : riskLevel;
            userSummary = userSummary == null ? "" : userSummary;
        }

        public ReviewDecision(boolean allow, String reason) {
            this(
                    allow ? ReviewDecisionType.ALLOW : ReviewDecisionType.DENY,
                    reason == null ? "" : reason,
                    allow ? RiskLevel.LOW : RiskLevel.HIGH,
                    "");
        }

        public boolean allow() {
            return decision == ReviewDecisionType.ALLOW;
        }

        public boolean escalateToUser() {
            return decision == ReviewDecisionType.ESCALATE_TO_USER;
        }

        public static ReviewDecision allowed(String reason) {
            return new ReviewDecision(ReviewDecisionType.ALLOW, reason, RiskLevel.LOW, "");
        }

        public static ReviewDecision denied(String reason, RiskLevel riskLevel) {
            return new ReviewDecision(ReviewDecisionType.DENY, reason, riskLevel, "");
        }

        public static ReviewDecision escalate(String reason, RiskLevel riskLevel, String userSummary) {
            return new ReviewDecision(ReviewDecisionType.ESCALATE_TO_USER, reason, riskLevel, userSummary);
        }
    }

    ReviewDecision review(ToolExecContext context, String toolName, String argumentsJson);
}
