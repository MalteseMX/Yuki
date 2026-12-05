package app.maltese.yuki.domain.tool;

/**
 * Dynamic LLM safety reviewer implemented by {@code agent} and invoked by {@code execution}
 * on high-risk or policy-escalated tool calls (fail-closed).
 */
public interface ToolReviewer {

    record ReviewDecision(boolean allow, String reason) {
    }

    ReviewDecision review(ToolExecContext context, String toolName, String argumentsJson);
}
