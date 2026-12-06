package app.maltese.yuki.api.conversation;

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
import app.maltese.yuki.domain.conversation.Conversation;
import app.maltese.yuki.domain.conversation.ConversationRepository;
import app.maltese.yuki.domain.conversation.FolderRepository;
import app.maltese.yuki.domain.conversation.Message;
import app.maltese.yuki.domain.conversation.MessageRole;
import app.maltese.yuki.domain.outbox.OutboxEvent;
import app.maltese.yuki.domain.outbox.OutboxRepository;
import app.maltese.yuki.domain.shared.JsonObject;
import app.maltese.yuki.domain.shared.ReasoningEffort;
import app.maltese.yuki.domain.shared.TokenUsage;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ConversationServiceTest {

    @Test
    void postMessageCreatesRunWritesContextAndPublishesOutboxThenSteersWhenActive() {
        FolderRepository folders = mock(FolderRepository.class);
        ConversationRepository conversations = mock(ConversationRepository.class);
        AgentRunRepository runs = mock(AgentRunRepository.class);
        ContextRepository contexts = mock(ContextRepository.class);
        OutboxRepository outbox = mock(OutboxRepository.class);
        RunCancellationPort cancellationPort = mock(RunCancellationPort.class);
        ObjectMapper mapper = new ObjectMapper();

        ConversationService service = new ConversationService(
                folders, conversations, runs, contexts, outbox,
                cancellationPort, new ContextItemCodec(mapper), mapper);

        UUID userId = UUID.randomUUID();
        UUID convId = UUID.randomUUID();
        Instant now = Instant.now();
        Conversation conv = new Conversation(
                convId, userId, null, "Plan", null, "gpt-5.2",
                ReasoningEffort.MEDIUM, JsonObject.EMPTY_OBJECT,
                1, 0L, 0L, false, null, now, now);

        when(conversations.findById(userId, convId)).thenReturn(Optional.of(conv));
        when(runs.findActiveRootRun(userId, convId)).thenReturn(Optional.empty());
        when(conversations.appendMessage(eq(userId), eq(convId), any(UUID.class), eq(MessageRole.USER), any(), any()))
                .thenAnswer(inv -> new Message(
                        UUID.randomUUID(), userId, convId, inv.getArgument(2),
                        1L, MessageRole.USER, inv.getArgument(4), new JsonObject(inv.getArgument(5)), now));

        // 1. First message creates a new root run and emits Debezium outbox event.
        ConversationService.PostMessageResult first = service.postMessage(
                userId, convId, "Help me plan my week", List.of(), null, null);
        assertThat(first.steering()).isFalse();
        assertThat(first.streamUrl()).contains(first.runId().toString());
        verify(runs, times(1)).create(any(NewAgentRun.class));
        verify(contexts, times(1)).appendItems(anyList());

        ArgumentCaptor<OutboxEvent> outboxCap = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(outbox, times(1)).publish(outboxCap.capture());
        assertThat(outboxCap.getValue().aggregateType()).isEqualTo(KafkaTopics.AGGREGATE_CONVERSATION_DISPATCH);
        assertThat(outboxCap.getValue().partitionKey()).isEqualTo(convId.toString());
        assertThat(outboxCap.getValue().eventType()).isEqualTo(EventType.CONVERSATION_MESSAGE_CREATED);

        // 2. While run is active, second message reuses active runId as mid-loop steering.
        AgentRun activeRun = new AgentRun(
                first.runId(), userId, convId, first.runId(), null, 0, "main",
                "conversation-loop:" + userId + ":" + convId, TriggerType.USER_MESSAGE,
                AgentRunStatus.RUNNING, 1, TokenUsage.ZERO, null, now, null);
        when(runs.findActiveRootRun(userId, convId)).thenReturn(Optional.of(activeRun));

        ConversationService.PostMessageResult second = service.postMessage(
                userId, convId, "Keep mornings free", List.of(), null, null);
        assertThat(second.steering()).isTrue();
        assertThat(second.runId()).isEqualTo(first.runId());
        verify(runs, times(1)).create(any(NewAgentRun.class)); // still only 1 created

        // 3. Cancel sets Redis flag immediately AND emits Debezium cancel outbox event.
        when(runs.findById(userId, first.runId())).thenReturn(Optional.of(activeRun));
        service.cancelRun(userId, convId, first.runId());

        verify(cancellationPort, times(1)).requestCancel(first.runId());
        verify(outbox, times(3)).publish(outboxCap.capture());
        assertThat(outboxCap.getValue().eventType()).isEqualTo(EventType.CONVERSATION_RUN_CANCEL);
    }
}
