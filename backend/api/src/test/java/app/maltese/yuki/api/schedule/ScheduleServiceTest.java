package app.maltese.yuki.api.schedule;

import app.maltese.yuki.api.error.ApiException;
import app.maltese.yuki.api.error.ErrorCode;
import app.maltese.yuki.common.event.EventType;
import app.maltese.yuki.common.kafka.KafkaTopics;
import app.maltese.yuki.domain.assistant.Assistant;
import app.maltese.yuki.domain.assistant.AssistantRepository;
import app.maltese.yuki.domain.assistant.AssistantSchedule;
import app.maltese.yuki.domain.assistant.AssistantScheduleRepository;
import app.maltese.yuki.domain.assistant.NewAssistantSchedule;
import app.maltese.yuki.domain.outbox.OutboxEvent;
import app.maltese.yuki.domain.outbox.OutboxRepository;
import app.maltese.yuki.domain.shared.RawJson;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ScheduleServiceTest {

    @Test
    void rejectsPastOnceScheduleAndEmitsOutboxSyncForValidCron() {
        UUID userId = UUID.randomUUID();
        UUID assistantId = UUID.randomUUID();
        UUID scheduleId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-16T12:00:00Z");

        AssistantRepository assistants = mock(AssistantRepository.class);
        AssistantScheduleRepository schedules = mock(AssistantScheduleRepository.class);
        OutboxRepository outbox = mock(OutboxRepository.class);

        when(assistants.findById(userId, assistantId)).thenReturn(Optional.of(new Assistant(
                assistantId, userId, "Yuki", null, "", "", "gpt-5.2",
                RawJson.EMPTY_OBJECT, RawJson.EMPTY_OBJECT, 0, 0, 0, 1, 0, false, false, now, now, now)));
        when(schedules.create(any(NewAssistantSchedule.class))).thenAnswer(invocation -> {
            NewAssistantSchedule request = invocation.getArgument(0);
            return new AssistantSchedule(scheduleId, userId, assistantId, request.name(), request.scheduleType(),
                    request.cronExpr(), request.intervalMinutes(), request.runAt(), request.timezone(),
                    request.promptPayload(), request.enabled(), "", null, now, now);
        });

        ScheduleService service = new ScheduleService(
                assistants, schedules, outbox, new ObjectMapper(), Clock.fixed(now, ZoneOffset.UTC));

        assertThatThrownBy(() -> service.create(userId, assistantId, "Past", "once", null, null,
                now.minusSeconds(10), "UTC", "Ping", true))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).code())
                .isEqualTo(ErrorCode.VALIDATION_ERROR);

        ScheduleService.ScheduleView created = service.create(
                userId, assistantId, "Morning Brief", "cron", "0 9 * * *",
                null, null, "Asia/Shanghai", "Summarize inbox", true);
        assertThat(created.id()).isEqualTo(scheduleId);

        ArgumentCaptor<OutboxEvent> outboxCaptor = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(outbox).publish(outboxCaptor.capture());
        assertThat(outboxCaptor.getValue().aggregateType()).isEqualTo(KafkaTopics.AGGREGATE_ASSISTANT_DISPATCH);
        assertThat(outboxCaptor.getValue().eventType()).isEqualTo(EventType.ASSISTANT_SCHEDULE_SYNC);
        assertThat(outboxCaptor.getValue().payload()).contains("\"action\":\"upsert\"");
    }
}
