package app.maltese.yuki.execution.tool;

import app.maltese.yuki.domain.shared.JsonObject;
import app.maltese.yuki.domain.tool.NewToolApproval;
import app.maltese.yuki.domain.tool.ProgramAccess;
import app.maltese.yuki.domain.tool.RiskLevel;
import app.maltese.yuki.domain.tool.ToolApproval;
import app.maltese.yuki.domain.tool.ToolApprovalRepository;
import app.maltese.yuki.domain.tool.ToolApprovalStatus;
import app.maltese.yuki.domain.tool.ToolAvcEvaluator;
import app.maltese.yuki.domain.tool.ToolExecContext;
import app.maltese.yuki.domain.tool.ToolHandler;
import app.maltese.yuki.domain.tool.ToolResult;
import app.maltese.yuki.domain.tool.ToolReviewer;
import app.maltese.yuki.domain.tool.ToolRisk;
import app.maltese.yuki.domain.tool.ToolSpec;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ToolApprovalEscalationTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void escalatesToUserApprovalBlocksTamperedArgumentsAndExecutesFrozenMatch() {
        DefaultToolRegistry registry = new DefaultToolRegistry();
        AtomicInteger executionCount = new AtomicInteger();
        registry.register(new ToolHandler() {
            @Override
            public ToolSpec spec() {
                return new ToolSpec("close_account", "Close account",
                        new JsonObject("{\"type\":\"object\",\"properties\":{\"confirm\":{\"type\":\"boolean\"}}}"),
                        ToolRisk.REVIEW_REQUIRED, ProgramAccess.NONE);
            }

            @Override
            public ToolResult execute(ToolExecContext context, String argumentsJson) {
                executionCount.incrementAndGet();
                return ToolResult.ok("closed");
            }
        });

        Map<UUID, ToolApproval> approvals = new ConcurrentHashMap<>();
        ToolApprovalRepository approvalRepo = mock(ToolApprovalRepository.class);
        when(approvalRepo.create(any(NewToolApproval.class))).thenAnswer(invocation -> {
            NewToolApproval request = invocation.getArgument(0);
            ToolApproval created = new ToolApproval(
                    request.id(), request.userId(), request.assistantId(), request.runId(), request.toolCallId(),
                    request.toolName(), request.argumentsJson(), request.argumentsSha256(), request.riskLevel(),
                    request.userSummary(), request.reason(), ToolApprovalStatus.PENDING, "", null,
                    request.expiresAt(), Instant.now());
            approvals.put(created.id(), created);
            return created;
        });
        when(approvalRepo.findById(any(), any())).thenAnswer(invocation ->
                Optional.ofNullable(approvals.get(invocation.getArgument(1))));

        ToolReviewer escalatingReviewer = (ctx, name, args) -> ToolReviewer.ReviewDecision.escalate(
                "Irreversible account deletion", RiskLevel.CRITICAL, "Confirm closing your account?");

        DefaultToolDispatcher dispatcher = new DefaultToolDispatcher(
                registry, null,
                (userId, toolName, args, callIndex) ->
                        new ToolAvcEvaluator.Decision(ToolAvcEvaluator.Action.REQUIRE_REVIEW, "r", "", 1L),
                escalatingReviewer, approvalRepo, null, null, null, null, MAPPER);

        UUID userId = UUID.randomUUID();
        UUID assistantId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        ToolExecContext context = new ToolExecContext(
                userId, assistantId, runId, runId, 0, 1, 1, UUID.randomUUID(), "main", "close my account");

        ToolResult escalated = dispatcher.execute(context, "close_account", "{\"confirm\":true}", 0);
        assertThat(escalated.isAwaitingApproval()).isTrue();
        assertThat(executionCount.get()).isZero();

        UUID approvalId = escalated.pendingApproval().approvalId();
        ToolApproval pending = approvals.get(approvalId);
        approvals.put(approvalId, new ToolApproval(
                pending.id(), pending.userId(), pending.assistantId(), pending.runId(), pending.toolCallId(),
                pending.toolName(), pending.argumentsJson(), pending.argumentsSha256(), pending.riskLevel(),
                pending.userSummary(), pending.reason(), ToolApprovalStatus.APPROVED, "ok",
                Instant.now(), pending.expiresAt(), pending.createdAt()));

        ToolResult tampered = dispatcher.execute(
                context.withApprovedApprovalId(approvalId), "close_account", "{\"confirm\":false}", 0);
        assertThat(tampered.error()).isTrue();
        assertThat(tampered.output()).contains("arguments_sha256");
        assertThat(executionCount.get()).isZero();

        ToolResult resumed = dispatcher.execute(
                context.withApprovedApprovalId(approvalId), "close_account", "{\"confirm\":true}", 0);
        assertThat(resumed.error()).isFalse();
        assertThat(resumed.output()).isEqualTo("closed");
        assertThat(executionCount.get()).isEqualTo(1);
    }
}
