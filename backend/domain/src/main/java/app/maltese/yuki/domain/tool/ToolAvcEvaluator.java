package app.maltese.yuki.domain.tool;

/**
 * Static Access Vector Cache (AVC) pre-gate implemented by {@code audit} and invoked by {@code execution}.
 */
public interface ToolAvcEvaluator {

    enum Action {
        ALLOW,
        REQUIRE_REVIEW,
        REQUIRE_USER_APPROVAL,
        DENY
    }

    record Decision(Action action, String rule, String reason, long policyVersion) {
    }

    Decision evaluate(String userId, String toolName, String argumentsJson, int callsInRun);
}
