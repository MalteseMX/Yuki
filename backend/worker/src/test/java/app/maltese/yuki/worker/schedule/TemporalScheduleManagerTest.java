package app.maltese.yuki.worker.schedule;

import app.maltese.yuki.domain.assistant.AssistantSchedule;
import app.maltese.yuki.domain.assistant.AssistantScheduleRepository;
import app.maltese.yuki.domain.assistant.ScheduleType;
import io.temporal.client.schedules.Schedule;
import io.temporal.client.schedules.ScheduleClient;
import io.temporal.client.schedules.ScheduleHandle;
import io.temporal.client.schedules.ScheduleOptions;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TemporalScheduleManagerTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-16T12:00:00Z");

    @Test
    void upsertsCronScheduleAndDeletesTemporalHandle() {
        UUID userId = UUID.randomUUID();
        UUID assistantId = UUID.randomUUID();
        UUID scheduleId = UUID.randomUUID();

        ScheduleClient scheduleClient = mock(ScheduleClient.class);
        ScheduleHandle handle = mock(ScheduleHandle.class);
        when(scheduleClient.getHandle(any())).thenReturn(handle);
        AssistantScheduleRepository repository = mock(AssistantScheduleRepository.class);

        AssistantSchedule cronSchedule = new AssistantSchedule(
                scheduleId, userId, assistantId, "Morning Brief", ScheduleType.CRON, "0 9 * * *",
                null, null, "Asia/Shanghai", "Check news", true, "", null, FIXED_NOW, FIXED_NOW);
        when(repository.findById(userId, scheduleId)).thenReturn(Optional.of(cronSchedule));

        TemporalScheduleManager manager = new TemporalScheduleManager(scheduleClient, repository);
        manager.syncSchedule(userId, assistantId, scheduleId, "upsert");

        String expectedTemporalId = TemporalScheduleManager.temporalScheduleId(userId, scheduleId);
        verify(scheduleClient).createSchedule(eq(expectedTemporalId), any(Schedule.class), any(ScheduleOptions.class));
        verify(repository).updateTemporalScheduleId(userId, scheduleId, expectedTemporalId);

        manager.syncSchedule(userId, assistantId, scheduleId, "delete");
        verify(handle).delete();
    }

    @Test
    void buildsSingleActionCalendarSpecForOnceSchedule() {
        UUID userId = UUID.randomUUID();
        UUID assistantId = UUID.randomUUID();
        UUID scheduleId = UUID.randomUUID();
        String temporalScheduleId = TemporalScheduleManager.temporalScheduleId(userId, scheduleId);

        AssistantSchedule onceSchedule = new AssistantSchedule(
                scheduleId, userId, assistantId, "Reminder", ScheduleType.ONCE, "", null,
                FIXED_NOW.plusSeconds(3600), "UTC", "Call dentist", true, "", null, FIXED_NOW, FIXED_NOW);

        Schedule built = TemporalScheduleManager.buildTemporalSchedule(onceSchedule, temporalScheduleId);

        assertThat(built.getState().isLimitedAction()).isTrue();
        assertThat(built.getState().getRemainingActions()).isEqualTo(1L);
        assertThat(built.getSpec().getCalendars()).hasSize(1);
    }
}
