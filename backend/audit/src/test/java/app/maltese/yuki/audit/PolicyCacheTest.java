package app.maltese.yuki.audit;

import app.maltese.yuki.domain.audit.RiskPolicy;
import app.maltese.yuki.domain.audit.RiskPolicyRepository;
import app.maltese.yuki.domain.tool.ToolAvcEvaluator;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PolicyCacheTest {

    @Test
    void builtinRulesDenyDestructiveCommandsEscalateAccountDeletionAndReviewHighBurst() {
        PolicyCache cache = new PolicyCache(null, new ObjectMapper());

        ToolAvcEvaluator.Decision safe = cache.evaluate("u1", "workspace_read", "{\"path\":\"notes.md\"}", 1);
        assertThat(safe.action()).isEqualTo(ToolAvcEvaluator.Action.ALLOW);

        ToolAvcEvaluator.Decision destructive = cache.evaluate("u1", "run_code", "{\"code\":\"rm -rf /\"}", 1);
        assertThat(destructive.action()).isEqualTo(ToolAvcEvaluator.Action.DENY);
        assertThat(destructive.rule()).isEqualTo("builtin-block-destructive-shell");

        ToolAvcEvaluator.Decision acctDelete = cache.evaluate(
                "u1", "mcp__browser__click", "{\"target\":\"delete account permanently\"}", 2);
        assertThat(acctDelete.action()).isEqualTo(ToolAvcEvaluator.Action.REQUIRE_USER_APPROVAL);

        ToolAvcEvaluator.Decision burst = cache.evaluate("u1", "web_search", "{\"query\":\"hello\"}", 25);
        assertThat(burst.action()).isEqualTo(ToolAvcEvaluator.Action.REQUIRE_REVIEW);
    }

    @Test
    void hotReloadSwitchesPolicyVersionAtomicallyAndRejectsInvalidSpecWithoutCorruption() {
        RiskPolicyRepository repo = mock(RiskPolicyRepository.class);
        when(repo.findActive()).thenReturn(Optional.of(new RiskPolicy(
                2L, true,
                "{\"rules\":[{\"id\":\"block-mcp\",\"action\":\"DENY\",\"toolPattern\":\"mcp__.*\",\"reason\":\"MCP paused\"}]}",
                "v2", null, Instant.now())));

        PolicyCache cache = new PolicyCache(repo, new ObjectMapper());
        assertThat(cache.currentVersion()).isEqualTo(2L);
        assertThat(cache.evaluate("u1", "mcp__gh__create_issue", "{}", 1).action())
                .isEqualTo(ToolAvcEvaluator.Action.DENY);

        cache.applySnapshot(3L,
                "{\"rules\":[{\"id\":\"approve-mcp\",\"action\":\"REQUIRE_USER_APPROVAL\",\"toolPattern\":\"mcp__.*\",\"reason\":\"Confirm MCP\"}]}");
        assertThat(cache.currentVersion()).isEqualTo(3L);
        assertThat(cache.evaluate("u1", "mcp__gh__create_issue", "{}", 1).action())
                .isEqualTo(ToolAvcEvaluator.Action.REQUIRE_USER_APPROVAL);

        assertThatThrownBy(() -> cache.applySnapshot(4L, "{bad-json"))
                .isInstanceOf(RuntimeException.class);
        assertThat(cache.currentVersion()).isEqualTo(3L);
    }
}
