package app.maltese.yuki.api.webhook;

import app.maltese.yuki.agent.context.ContextItemCodec;
import app.maltese.yuki.common.event.EventType;
import app.maltese.yuki.domain.agent.AgentRunRepository;
import app.maltese.yuki.domain.agent.ContextRepository;
import app.maltese.yuki.domain.assistant.Assistant;
import app.maltese.yuki.domain.assistant.AssistantRepository;
import app.maltese.yuki.domain.assistant.AssistantWebhook;
import app.maltese.yuki.domain.assistant.AssistantWebhookRepository;
import app.maltese.yuki.domain.assistant.NewAssistantWebhook;
import app.maltese.yuki.domain.outbox.OutboxEvent;
import app.maltese.yuki.domain.outbox.OutboxRepository;
import app.maltese.yuki.domain.shared.RawJson;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WebhookServiceTest {

    @Test
    void returnsOneTimeTokenAndDispatchesPublicWebhookTrigger() {
        UUID userId = UUID.randomUUID();
        UUID assistantId = UUID.randomUUID();
        UUID webhookId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-16T12:00:00Z");
        ObjectMapper mapper = new ObjectMapper();

        AssistantRepository assistants = mock(AssistantRepository.class);
        AssistantWebhookRepository webhooks = mock(AssistantWebhookRepository.class);
        AgentRunRepository runs = mock(AgentRunRepository.class);
        ContextRepository contexts = mock(ContextRepository.class);
        OutboxRepository outbox = mock(OutboxRepository.class);

        Assistant assistant = new Assistant(assistantId, userId, "Yuki", null, "", "", "gpt-5.2",
                RawJson.EMPTY_OBJECT, RawJson.EMPTY_OBJECT, 0, 0, 0, 1, 0, false, false, now, now, now);
        when(assistants.findById(userId, assistantId)).thenReturn(Optional.of(assistant));
        when(webhooks.create(any(NewAssistantWebhook.class))).thenAnswer(invocation -> {
            NewAssistantWebhook request = invocation.getArgument(0);
            return new AssistantWebhook(webhookId, userId, assistantId, request.name(), request.description(),
                    request.tokenHash(), request.tokenPrefix(), true, false, 0, null, "", "", now, now);
        });

        WebhookService service = new WebhookService(
                assistants, webhooks, runs, contexts, outbox, null,
                new ContextItemCodec(mapper), mapper, Clock.fixed(now, ZoneOffset.UTC));

        WebhookService.WebhookView created = service.create(userId, assistantId, "CI Hook", "Alerts", true);
        assertThat(created.token()).startsWith("ywh_");
        assertThat(created.path()).isEqualTo("/api/v1/hooks/" + created.token());

        String tokenHash = WebhookService.sha256Hex(created.token());
        when(webhooks.findActiveByTokenHash(tokenHash)).thenReturn(Optional.of(new AssistantWebhook(
                webhookId, userId, assistantId, "CI Hook", "Alerts", tokenHash, created.tokenPrefix(),
                true, false, 0, null, "", "", now, now)));

        Map<String, Object> result = service.triggerPublic(created.token(), "{\"status\":\"failed\"}");
        assertThat(result).containsEntry("accepted", true);
        verify(webhooks).recordTrigger(eq(webhookId), eq(now), eq("accepted"), eq(""));
        ArgumentCaptor<OutboxEvent> outboxCaptor = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(outbox).publish(outboxCaptor.capture());
        assertThat(outboxCaptor.getValue().eventType()).isEqualTo(EventType.ASSISTANT_WEBHOOK_TRIGGERED);
    }
}
