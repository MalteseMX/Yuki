package app.maltese.yuki.execution.tool;

import app.maltese.yuki.domain.agent.RunEventPublisher;
import app.maltese.yuki.domain.agent.RunEventType;
import app.maltese.yuki.domain.shared.JsonObject;
import app.maltese.yuki.domain.tool.ProgramAccess;
import app.maltese.yuki.domain.tool.ReviewDecisionType;
import app.maltese.yuki.domain.tool.ToolAvcEvaluator;
import app.maltese.yuki.domain.tool.ToolCallRepository;
import app.maltese.yuki.domain.tool.ToolCallStatus;
import app.maltese.yuki.domain.tool.ToolExecContext;
import app.maltese.yuki.domain.tool.ToolHandler;
import app.maltese.yuki.domain.tool.ToolResult;
import app.maltese.yuki.domain.tool.ToolReviewer;
import app.maltese.yuki.domain.tool.ToolRisk;
import app.maltese.yuki.domain.tool.ToolSpec;
import app.maltese.yuki.execution.desktop.DisabledDesktopProvider;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class DefaultToolDispatcherTest {

    @Test
    void dispatcherEnforcesSchemaAvcAndFailClosedReviewer() {
        DefaultToolRegistry registry = new DefaultToolRegistry();
        ToolSpec safeSpec = new ToolSpec(
                "echo",
                "Echo message",
                new JsonObject("""
                        {"type":"object","properties":{"text":{"type":"string"}},"required":["text"]}
                        """),
                ToolRisk.SAFE,
                ProgramAccess.READ);
        registry.register(new ToolHandler() {
            @Override
            public ToolSpec spec() {
                return safeSpec;
            }

            @Override
            public ToolResult execute(ToolExecContext context, String argumentsJson) {
                return ToolResult.ok("echo:" + argumentsJson);
            }
        });

        ToolSpec riskySpec = new ToolSpec(
                "delete_all",
                "Dangerous op",
                JsonObject.EMPTY_OBJECT,
                ToolRisk.REVIEW_REQUIRED,
                ProgramAccess.NONE);
        registry.register(new ToolHandler() {
            @Override
            public ToolSpec spec() {
                return riskySpec;
            }

            @Override
            public ToolResult execute(ToolExecContext context, String argumentsJson) {
                return ToolResult.ok("deleted");
            }
        });

        ToolCallRepository repo = mock(ToolCallRepository.class);
        RunEventPublisher pub = mock(RunEventPublisher.class);
        ToolAvcEvaluator avc = (uid, name, args, idx) ->
                "blocked".equals(args)
                        ? new ToolAvcEvaluator.Decision(ToolAvcEvaluator.Action.DENY, "r1", "banned", 1L)
                        : new ToolAvcEvaluator.Decision(ToolAvcEvaluator.Action.ALLOW, "", "", 1L);
        ToolReviewer failingReviewer = (ctx, name, args) -> {
            throw new RuntimeException("LLM timeout");
        };

        DefaultToolDispatcher dispatcher = new DefaultToolDispatcher(
                registry, repo, avc, failingReviewer, pub, new ObjectMapper());

        ToolExecContext ctx = new ToolExecContext(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                1, 1, UUID.randomUUID(), "main", "goal");

        // 1. Missing required param -> rejected by schema validator
        ToolResult badSchema = dispatcher.execute(ctx, "echo", "{}", 0);
        assertThat(badSchema.error()).isTrue();
        assertThat(badSchema.output()).contains("missing required parameter: text");

        // 2. Valid call -> succeeds and completes tool_calls record
        ToolResult ok = dispatcher.execute(ctx, "echo", "{\"text\":\"hi\"}", 0);
        assertThat(ok.error()).isFalse();
        assertThat(ok.output()).contains("hi");
        verify(repo).complete(eq(ctx.toolCallId()), eq(ToolCallStatus.SUCCEEDED),
                eq(ReviewDecisionType.SKIPPED), eq(""), anyString(), anyInt());

        // 3. Review-required tool with throwing reviewer -> fail-closed BLOCKED_BY_REVIEWER
        ToolResult failClosed = dispatcher.execute(ctx, "delete_all", "{}", 1);
        assertThat(failClosed.error()).isTrue();
        assertThat(failClosed.output()).contains("fail-closed");
        verify(pub).publishRunEvent(eq(ctx.rootRunId()), eq(RunEventType.RUN_TOOL_REVIEWED), anyString());

        // 4. DisabledDesktopProvider placeholder
        DisabledDesktopProvider desktop = new DisabledDesktopProvider();
        assertThat(desktop.isEnabled()).isFalse();
        assertThatThrownBy(() -> desktop.issueViewerTicket(UUID.randomUUID()))
                .isInstanceOf(UnsupportedOperationException.class);
    }
}
