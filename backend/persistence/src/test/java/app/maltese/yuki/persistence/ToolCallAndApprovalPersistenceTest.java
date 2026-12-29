package app.maltese.yuki.persistence;

import app.maltese.yuki.domain.account.NewUserAccount;
import app.maltese.yuki.domain.account.UserAccount;
import app.maltese.yuki.domain.agent.NewAgentRun;
import app.maltese.yuki.domain.agent.TriggerType;
import app.maltese.yuki.domain.assistant.Assistant;
import app.maltese.yuki.domain.assistant.NewAssistant;
import app.maltese.yuki.domain.shared.RawJson;
import app.maltese.yuki.domain.tool.NewToolApproval;
import app.maltese.yuki.domain.tool.NewToolCall;
import app.maltese.yuki.domain.tool.ReviewDecisionType;
import app.maltese.yuki.domain.tool.RiskLevel;
import app.maltese.yuki.domain.tool.ToolApproval;
import app.maltese.yuki.domain.tool.ToolApprovalStatus;
import app.maltese.yuki.domain.tool.ToolCallRecord;
import app.maltese.yuki.domain.tool.ToolCallStatus;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class ToolCallAndApprovalPersistenceTest {

    private static PostgresTestContainerSupport.IsolatedDatabase db;

    @BeforeAll
    static void setUp() {
        db = PostgresTestContainerSupport.openIsolatedDatabase("tool_approvals");
    }

    @AfterAll
    static void tearDown() {
        if (db != null) {
            db.close();
        }
    }

    @Test
    void tracksToolCallCompletionAndApprovalDecisionAndExpiryLifecycle() {
        JooqUserAccountRepository users = new JooqUserAccountRepository(db.dsl());
        JooqAssistantRepository assistants = new JooqAssistantRepository(db.dsl());
        JooqAgentRunRepository runs = new JooqAgentRunRepository(db.dsl());
        JooqToolCallRepository toolCalls = new JooqToolCallRepository(db.dsl());
        JooqToolApprovalRepository approvals = new JooqToolApprovalRepository(db.dsl());

        UserAccount user = users.create(new NewUserAccount(
                "tools@yuki.dev", "tools_user", "hash", "Tools User", "", RawJson.EMPTY_OBJECT));
        Assistant assistant = assistants.create(new NewAssistant(
                user.id(), "Tool Assistant", null, "", "", "gpt-5.2",
                RawJson.EMPTY_OBJECT, RawJson.EMPTY_OBJECT));
        UUID runId = UUID.randomUUID();
        runs.create(new NewAgentRun(runId, user.id(), assistant.id(), runId, null, 0, "main",
                "assistant-loop:" + user.id() + ":" + assistant.id(), TriggerType.USER_MESSAGE));

        UUID callId = UUID.randomUUID();
        ToolCallRecord created = toolCalls.create(new NewToolCall(
                callId, user.id(), assistant.id(), runId, 1, 1, null, null,
                "call_1", "workspace_write", "{\"path\":\"weekly-plan.md\"}"));
        assertThat(created.status()).isEqualTo(ToolCallStatus.RUNNING);

        toolCalls.complete(callId, ToolCallStatus.SUCCEEDED, ReviewDecisionType.SKIPPED, "", "written", 18);
        List<ToolCallRecord> listed = toolCalls.listByRunId(user.id(), runId);
        assertThat(listed).hasSize(1);
        assertThat(listed.get(0).status()).isEqualTo(ToolCallStatus.SUCCEEDED);
        assertThat(listed.get(0).durationMs()).isEqualTo(18);

        Instant now = Instant.now();
        ToolApproval pending = approvals.create(new NewToolApproval(
                null, user.id(), assistant.id(), runId, callId,
                "browser_click", "{\"selector\":\"#delete-account\"}", "sha256-frozen-1",
                RiskLevel.CRITICAL, "Click 'Delete Account' on example.com",
                "Irreversible account deletion requires explicit user confirmation",
                now.plusSeconds(600)));
        assertThat(approvals.listByAssistant(user.id(), assistant.id(), ToolApprovalStatus.PENDING, 10))
                .extracting(ToolApproval::id)
                .containsExactly(pending.id());

        ToolApproval approved = approvals.decide(
                user.id(), pending.id(), ToolApprovalStatus.APPROVED, "Confirmed by user", now.plusSeconds(5))
                .orElseThrow();
        assertThat(approved.status()).isEqualTo(ToolApprovalStatus.APPROVED);
        assertThat(approvals.decide(
                user.id(), pending.id(), ToolApprovalStatus.REJECTED, "Too late", now.plusSeconds(6)))
                .isEmpty();

        ToolApproval expiring = approvals.create(new NewToolApproval(
                null, user.id(), assistant.id(), runId, callId,
                "mcp_delete_repo", "{\"repo\":\"demo\"}", "sha256-frozen-2",
                RiskLevel.HIGH, "Delete GitHub repository demo",
                "Destructive remote mutation",
                now.plusSeconds(60)));
        assertThat(approvals.expirePending(now.plusSeconds(120), 10)).isEqualTo(1);
        assertThat(approvals.findById(user.id(), expiring.id()).orElseThrow().status())
                .isEqualTo(ToolApprovalStatus.EXPIRED);
    }
}
