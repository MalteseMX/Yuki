package app.maltese.yuki.api.schedule;

import app.maltese.yuki.agent.context.ContextItemCodec;
import app.maltese.yuki.api.error.ApiException;
import app.maltese.yuki.api.error.ErrorCode;
import app.maltese.yuki.api.webhook.WebhookService;
import app.maltese.yuki.common.event.EventType;
import app.maltese.yuki.common.kafka.KafkaTopics;
import app.maltese.yuki.domain.agent.AgentRunRepository;
import app.maltese.yuki.domain.agent.ContextRepository;
import app.maltese.yuki.domain.assistant.Assistant;
import app.maltese.yuki.domain.assistant.AssistantRepository;
import app.maltese.yuki.domain.assistant.AssistantSchedule;
import app.maltese.yuki.domain.assistant.AssistantScheduleRepository;
import app.maltese.yuki.domain.assistant.AssistantWebhook;
import app.maltese.yuki.domain.assistant.AssistantWebhookRepository;
import app.maltese.yuki.domain.assistant.NewAssistantSchedule;
import app.maltese.yuki.domain.assistant.NewAssistantWebhook;
import app.maltese.yuki.domain.assistant.ScheduleType;
import app.maltese.yuki.domain.outbox.OutboxEvent;
import app.maltese.yuki.domain.outbox.OutboxRepository;
import app.maltese.yuki.domain.shared.JsonObject;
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
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ScheduleAndWebhookServiceTest {

    @Test
    void scheduleServicePublishesOutboxSyncEventAndValidatesFutureOnce() {
        UUID uid = UUID.randomUUID();
        UUID aid = UUID.randomUUID();
        UUID sid = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-16T12:00:00Z");
        Clock clock = Clock.fixed(now, ZoneOffset.UTC);

        AssistantRepository assistants = mock(AssistantRepository.class);
        AssistantScheduleRepository schedules = mock(AssistantScheduleRepository.class);
        OutboxRepository outbox = mock(OutboxRepository.class);

        when(assistants.findById(uid, aid)).thenReturn(Optional.of(new Assistant(
                aid, uid, "Yuki", null, "", "", "gpt-5.2",
                JsonObject.EMPTY_OBJECT, JsonObject.EMPTY_OBJECT, 0, 0, 0, 1, 0, false, false, now, now, now)));
        when(schedules.create(any(NewAssistantSchedule.class))).thenAnswer(inv -> {
            NewAssistantSchedule req = inv.getArgument(0);
            return new AssistantSchedule(sid, uid, aid, req.name(), req.scheduleType(), req.cronExpr(),
                    req.intervalMinutes(), req.runAt(), req.timezone(), req.promptPayload(), req.enabled(),
                    "", null, now, now);
        });

        ScheduleService service = new ScheduleService(assistants, schedules, outbox, new ObjectMapper(), clock);

        // Past 'once' schedule rejected
        assertThatThrownBy(() -> service.create(uid, aid, "Past", "once", null, null,
                now.minusSeconds(10), "UTC", "Ping", true))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).code())
                .isEqualTo(ErrorCode.VALIDATION_ERROR);

        // Valid cron schedule emits Outbox assistant.schedule.sync for Temporal Schedule sync
        ScheduleService.ScheduleView created = service.create(
                uid, aid, "Morning Brief", "cron", "0 9 * * *", null, null, "Asia/Shanghai", "Summarize inbox", true);
        assertThat(created.id()).isEqualTo(sid);

        ArgumentCaptor<OutboxEvent> cap = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(outbox).publish(cap.capture());
        assertThat(cap.getValue().aggregateType()).isEqualTo(KafkaTopics.AGGREGATE_ASSISTANT_DISPATCH);
        assertThat(cap.getValue().eventType()).isEqualTo(EventType.ASSISTANT_SCHEDULE_SYNC);
        assertThat(cap.getValue().payload()).contains("\"action\":\"upsert\"");
    }

    @Test
    void webhookServiceReturnsOneTimeTokenAndDispatchesPublicTrigger() {
        UUID uid = UUID.randomUUID();
        UUID aid = UUID.randomUUID();
        UUID wid = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-16T12:00:00Z");
        Clock clock = Clock.fixed(now, ZoneOffset.UTC);
        ObjectMapper mapper = new ObjectMapper();

        AssistantRepository assistants = mock(AssistantRepository.class);
        AssistantWebhookRepository webhooks = mock(AssistantWebhookRepository.class);
        AgentRunRepository runs = mock(AgentRunRepository.class);
        ContextRepository contexts = mock(ContextRepository.class);
        OutboxRepository outbox = mock(OutboxRepository.class);

        Assistant assistant = new Assistant(aid, uid, "Yuki", null, "", "", "gpt-5.2",
                JsonObject.EMPTY_OBJECT, JsonObject.EMPTY_OBJECT, 0, 0, 0, 1, 0, false, false, now, now, now);
        when(assistants.findById(uid, aid)).thenReturn(Optional.of(assistant));
        when(webhooks.create(any(NewAssistantWebhook.class))).thenAnswer(inv -> {
            NewAssistantWebhook req = inv.getArgument(0);
            return new AssistantWebhook(wid, uid, aid, req.name(), req.description(),
                    req.tokenHash(), req.tokenPrefix(), true, false, 0, null, "", "", now, now);
        });

        WebhookService service = new WebhookService(
                assistants, webhooks, runs, contexts, outbox, null, new ContextItemCodec(mapper), mapper, clock);

        WebhookService.WebhookView created = service.create(uid, aid, "CI Hook", "Alerts", true);
        assertThat(created.token()).startsWith("ywh_");
        assertThat(created.path()).isEqualTo("/api/v1/hooks/" + created.token());

        String hash = WebhookService.sha256Hex(created.token());
        when(webhooks.findActiveByTokenHash(hash)).thenReturn(Optional.of(new AssistantWebhook(
                wid, uid, aid, "CI Hook", "Alerts", hash, created.tokenPrefix(),
                true, false, 0, null, "", "", now, now)));

        Map<String, Object> result = service.triggerPublic(created.token(), "{\"status\":\"failed\"}");
        assertThat(result).containsEntry("accepted", true);
        verify(webhooks).recordTrigger(eq(wid), eq(now), eq("accepted"), eq(""));
        ArgumentCaptor<OutboxEvent> cap = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(outbox).publish(cap.capture());
        assertThat(cap.getValue().eventType()).isEqualTo(EventType.ASSISTANT_WEBHOOK_TRIGGERED);
    }
}
