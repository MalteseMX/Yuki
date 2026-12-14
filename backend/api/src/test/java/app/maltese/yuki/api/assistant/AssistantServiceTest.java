package app.maltese.yuki.api.assistant;

import app.maltese.yuki.agent.context.ContextItemCodec;
import app.maltese.yuki.common.event.EventType;
import app.maltese.yuki.common.kafka.KafkaTopics;
import app.maltese.yuki.domain.agent.AgentRun;
import app.maltese.yuki.domain.agent.AgentRunRepository;
import app.maltese.yuki.domain.agent.AgentRunStatus;
import app.maltese.yuki.domain.agent.ContextRepository;
import app.maltese.yuki.domain.agent.NewAgentRun;
import app.maltese.yuki.domain.agent.NewContextItem;
import app.maltese.yuki.domain.agent.RunCancellationPort;
import app.maltese.yuki.domain.agent.TriggerType;
import app.maltese.yuki.domain.agent.WsEventPublisher;
import app.maltese.yuki.domain.agent.WsEventType;
import app.maltese.yuki.domain.assistant.Assistant;
import app.maltese.yuki.domain.assistant.AssistantMessage;
import app.maltese.yuki.domain.assistant.AssistantRepository;
import app.maltese.yuki.domain.assistant.AssistantTemplateRepository;
import app.maltese.yuki.domain.assistant.NewAssistantMessage;
import app.maltese.yuki.domain.outbox.OutboxEvent;
import app.maltese.yuki.domain.outbox.OutboxRepository;
import app.maltese.yuki.domain.shared.JsonObject;
import app.maltese.yuki.domain.shared.TokenUsage;
import app.maltese.yuki.domain.tool.RiskLevel;
import app.maltese.yuki.domain.tool.ToolApproval;
import app.maltese.yuki.domain.tool.ToolApprovalRepository;
import app.maltese.yuki.domain.tool.ToolApprovalStatus;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AssistantServiceTest {

    @Test
    void sendMessageMarkReadCancelRunAndDecideApprovalPublishOutboxAndWsEvents() {
        UUID userId = UUID.randomUUID();
        UUID assistantId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-15T12:00:00Z");
        Clock clock = Clock.fixed(now, ZoneOffset.UTC);
        ObjectMapper mapper = new ObjectMapper();

        AssistantRepository assistants = mock(AssistantRepository.class);
        AssistantTemplateRepository templates = mock(AssistantTemplateRepository.class);
        AgentRunRepository runs = mock(AgentRunRepository.class);
        ContextRepository contexts = mock(ContextRepository.class);
        OutboxRepository outbox = mock(OutboxRepository.class);
        ToolApprovalRepository approvals = mock(ToolApprovalRepository.class);
        RunCancellationPort cancelPort = mock(RunCancellationPort.class);
        WsEventPublisher ws = mock(WsEventPublisher.class);

        Assistant assistant = new Assistant(
                assistantId, userId, "Yuki", null, "Personal AI", "Be helpful",
                "gpt-5.2", new JsonObject("{\"coalesceMs\":1200}"), JsonObject.EMPTY_OBJECT,
                5L, 3L, 2, 1, 0L, false, false, now, now, now);
        when(assistants.findById(userId, assistantId)).thenReturn(Optional.of(assistant));
        UUID messageId = UUID.randomUUID();
        when(assistants.appendMessage(any(NewAssistantMessage.class))).thenAnswer(inv -> {
            NewAssistantMessage req = inv.getArgument(0);
            assertThat(req.runId()).isNull();
            return new AssistantMessage(
                    messageId, req.userId(), req.assistantId(), 6L, req.clientMsgId(),
                    req.role(), req.senderType(), req.runId(), req.toolCallId(),
                    req.contentText(), req.partsJson(), req.replyToSeq(), now, now);
        });
        when(assistants.attachMessageRunId(eq(messageId), any(UUID.class))).thenAnswer(inv -> {
            UUID attachedRunId = inv.getArgument(1);
            return Optional.of(new AssistantMessage(
                    messageId, userId, assistantId, 6L, "cli-msg-1",
                    app.maltese.yuki.domain.assistant.MessageRole.USER,
                    app.maltese.yuki.domain.assistant.MessageSenderType.USER,
                    attachedRunId, null, "Check my schedule",
                    new JsonObject("[{\"type\":\"text\",\"text\":\"Check my schedule\"}]"), null, now, now));
        });

        AssistantService service = new AssistantService(
                assistants, templates, runs, contexts, outbox, approvals,
                cancelPort, ws, new ContextItemCodec(mapper), mapper, clock);

        // 1. Send message -> appends message with null runId, creates agent_run, then attaches runId
        AssistantService.MessageView msg = service.sendMessage(
                userId, assistantId, "cli-msg-1", "Check my schedule", null, null);
        assertThat(msg.seq()).isEqualTo(6L);
        assertThat(msg.clientMsgId()).isEqualTo("cli-msg-1");
        assertThat(msg.role()).isEqualTo("user");
        assertThat(msg.runId()).isNotNull();

        ArgumentCaptor<NewAgentRun> runCap = ArgumentCaptor.forClass(NewAgentRun.class);
        InOrder order = inOrder(assistants, runs);
        order.verify(assistants).appendMessage(any(NewAssistantMessage.class));
        order.verify(runs).create(runCap.capture());
        order.verify(assistants).attachMessageRunId(messageId, runCap.getValue().id());
        assertThat(msg.runId()).isEqualTo(runCap.getValue().id());

        verify(contexts).appendItems(any());
        ArgumentCaptor<OutboxEvent> outboxCap = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(outbox).publish(outboxCap.capture());
        assertThat(outboxCap.getValue().aggregateType()).isEqualTo(KafkaTopics.AGGREGATE_ASSISTANT_DISPATCH);
        assertThat(outboxCap.getValue().eventType()).isEqualTo(EventType.ASSISTANT_MESSAGE_CREATED);
        assertThat(outboxCap.getValue().payload()).contains("\"coalesceMs\":1200");
        verify(ws).publishToUser(eq(userId), eq(assistantId), eq(WsEventType.MESSAGE_CREATED), anyString());

        // 1b. Duplicate retry with same clientMsgId -> returns original message without creating a second run
        AssistantMessage existing = new AssistantMessage(
                messageId, userId, assistantId, 6L, "cli-msg-1",
                app.maltese.yuki.domain.assistant.MessageRole.USER,
                app.maltese.yuki.domain.assistant.MessageSenderType.USER,
                msg.runId(), null, "Check my schedule",
                new JsonObject("[{\"type\":\"text\",\"text\":\"Check my schedule\"}]"), null, now, now);
        when(assistants.appendMessage(any(NewAssistantMessage.class))).thenReturn(existing);
        AssistantService.MessageView retryMsg = service.sendMessage(
                userId, assistantId, "cli-msg-1", "Check my schedule", null, null);
        assertThat(retryMsg.runId()).isEqualTo(msg.runId());
        verify(runs, times(1)).create(any(NewAgentRun.class));
        verify(outbox, times(1)).publish(any(OutboxEvent.class));

        // 2. Mark read -> broadcasts assistant.unread_updated
        Assistant readAssistant = new Assistant(
                assistantId, userId, "Yuki", null, "Personal AI", "Be helpful",
                "gpt-5.2", JsonObject.EMPTY_OBJECT, JsonObject.EMPTY_OBJECT,
                6L, 6L, 0, 1, 0L, false, false, now, now, now);
        when(assistants.markRead(userId, assistantId, 6L)).thenReturn(Optional.of(readAssistant));
        AssistantService.MarkReadView readView = service.markRead(userId, assistantId, 6L);
        assertThat(readView.lastReadSeq()).isEqualTo(6L);
        assertThat(readView.unreadCount()).isEqualTo(0);
        verify(ws).publishToUser(eq(userId), eq(assistantId), eq(WsEventType.ASSISTANT_UNREAD_UPDATED), anyString());

        // 3. Cancel run -> marks Redis cancel flag + writes Outbox cancel
        UUID runId = UUID.randomUUID();
        AgentRun run = new AgentRun(
                runId, userId, assistantId, runId, null, 0, "main", "wf-1",
                TriggerType.USER_MESSAGE, AgentRunStatus.RUNNING, 1, TokenUsage.ZERO, null, now, null);
        when(runs.findById(userId, runId)).thenReturn(Optional.of(run));
        service.cancelRun(userId, runId);
        verify(cancelPort).requestCancel(runId);

        // 4. Decide approval -> transitions row, writes Outbox assistant.approval.decided, broadcasts WS approval.resolved
        UUID approvalId = UUID.randomUUID();
        ToolApproval approved = new ToolApproval(
                approvalId, userId, assistantId, runId, UUID.randomUUID(),
                "browser_click", "{\"selector\":\"#delete-account\"}", "a".repeat(64),
                RiskLevel.CRITICAL, "Confirm account deletion", "Irreversible action",
                ToolApprovalStatus.APPROVED, "User confirmed", now, now.plusSeconds(300), now);
        when(approvals.decide(userId, approvalId, ToolApprovalStatus.APPROVED, "User confirmed", now))
                .thenReturn(Optional.of(approved));

        AssistantService.ToolApprovalView decidedView = service.decideApproval(
                userId, approvalId, "approved", "User confirmed");
        assertThat(decidedView.status()).isEqualTo("approved");
        assertThat(decidedView.riskLevel()).isEqualTo("critical");
        verify(ws).publishToUser(eq(userId), eq(assistantId), eq(WsEventType.APPROVAL_RESOLVED), anyString());
    }
}
