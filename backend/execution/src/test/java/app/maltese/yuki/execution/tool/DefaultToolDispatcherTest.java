package app.maltese.yuki.execution.tool;

import app.maltese.yuki.domain.agent.WsEventPublisher;
import app.maltese.yuki.domain.agent.WsEventType;
import app.maltese.yuki.domain.assistant.AssistantMessage;
import app.maltese.yuki.domain.assistant.AssistantRepository;
import app.maltese.yuki.domain.assistant.MessageRole;
import app.maltese.yuki.domain.assistant.MessageSenderType;
import app.maltese.yuki.domain.assistant.NewAssistantMessage;
import app.maltese.yuki.domain.outbox.OutboxEvent;
import app.maltese.yuki.domain.outbox.OutboxRepository;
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
import app.maltese.yuki.execution.browser.DisabledBrowserProvider;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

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
        ToolAvcEvaluator avc = (uid, name, args, idx) ->
                "blocked".equals(args)
                        ? new ToolAvcEvaluator.Decision(ToolAvcEvaluator.Action.DENY, "r1", "banned", 1L)
                        : new ToolAvcEvaluator.Decision(ToolAvcEvaluator.Action.ALLOW, "", "", 1L);
        ToolReviewer failingReviewer = (ctx, name, args) -> {
            throw new RuntimeException("LLM timeout");
        };

        DefaultToolDispatcher dispatcher = new DefaultToolDispatcher(
                registry, repo, avc, failingReviewer, new ObjectMapper());

        ToolExecContext ctx = new ToolExecContext(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                0, 1, 1, UUID.randomUUID(), "main", "goal");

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
        verify(repo).complete(eq(ctx.toolCallId()), eq(ToolCallStatus.BLOCKED_BY_REVIEWER),
                eq(ReviewDecisionType.DENY), anyString(), anyString(), anyInt());

        // 4. DisabledBrowserProvider placeholder
        DisabledBrowserProvider browser = new DisabledBrowserProvider();
        assertThat(browser.isEnabled()).isFalse();
        assertThatThrownBy(() -> browser.issueViewerTicket(UUID.randomUUID(), UUID.randomUUID()))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void sendMessageToolDeliversForMainAssistantAndBlocksSubAgents() {
        UUID userId = UUID.randomUUID();
        UUID assistantId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        UUID toolCallId = UUID.randomUUID();
        UUID msgId = UUID.randomUUID();

        AssistantRepository assistantRepo = mock(AssistantRepository.class);
        WsEventPublisher wsPublisher = mock(WsEventPublisher.class);
        OutboxRepository outboxRepo = mock(OutboxRepository.class);
        ObjectMapper mapper = new ObjectMapper();

        when(assistantRepo.appendMessage(any(NewAssistantMessage.class))).thenAnswer(inv -> {
            NewAssistantMessage req = inv.getArgument(0);
            Instant now = Instant.now();
            return new AssistantMessage(
                    msgId, req.userId(), req.assistantId(), 42L, req.clientMsgId(),
                    req.role(), req.senderType(), req.runId(), req.toolCallId(),
                    req.contentText(), req.partsJson(), req.replyToSeq(), now, now);
        });

        SendMessageTool tool = new SendMessageTool(assistantRepo, wsPublisher, outboxRepo, mapper);
        DefaultToolRegistry registry = new DefaultToolRegistry();
        registry.register(tool);
        DefaultToolDispatcher dispatcher = new DefaultToolDispatcher(registry, null, null, null, mapper);

        // Main assistant (depth = 0) succeeds and publishes camelCase WS event + push outbox
        ToolExecContext mainCtx = new ToolExecContext(
                userId, assistantId, runId, runId, 0, 1, 1, toolCallId, "main", "reply");
        ToolResult ok = dispatcher.execute(mainCtx, SendMessageTool.TOOL_NAME,
                "{\"text\":\"Morning briefing ready!\",\"replyToSeq\":41}", 0);
        assertThat(ok.error()).isFalse();
        assertThat(ok.output()).contains("\"delivered\":true").contains("\"seq\":42");

        ArgumentCaptor<String> wsDataCaptor = ArgumentCaptor.forClass(String.class);
        verify(wsPublisher).publishToUser(eq(userId), eq(assistantId), eq(WsEventType.MESSAGE_CREATED), wsDataCaptor.capture());
        assertThat(wsDataCaptor.getValue())
                .contains("\"assistantId\":\"" + assistantId + "\"")
                .contains("\"senderType\":\"send_message_tool\"")
                .contains("\"replyToSeq\":41");

        verify(outboxRepo).publish(any(OutboxEvent.class));

        // Sub-agent (depth = 1) is strictly forbidden from calling send_message
        ToolExecContext subCtx = new ToolExecContext(
                userId, assistantId, runId, UUID.randomUUID(), 1, 1, 1, UUID.randomUUID(), "researcher", "subtask");
        ToolResult denied = dispatcher.execute(subCtx, SendMessageTool.TOOL_NAME,
                "{\"text\":\"Should not bypass main assistant\"}", 1);
        assertThat(denied.error()).isTrue();
        assertThat(denied.output()).contains("forbidden for sub-agents");
        verify(assistantRepo).appendMessage(any()); // still only 1 call total
    }
}
