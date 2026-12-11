package app.maltese.yuki.worker.schedule;

import app.maltese.yuki.domain.assistant.AssistantSchedule;
import app.maltese.yuki.domain.assistant.AssistantScheduleRepository;
import app.maltese.yuki.domain.assistant.ScheduleType;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.worker.temporal.AssistantWorkflowIds;
import app.maltese.yuki.worker.temporal.ScheduleTriggerWorkflow;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.temporal.api.enums.v1.ScheduleOverlapPolicy;
import io.temporal.client.WorkflowOptions;
import io.temporal.client.schedules.Schedule;
import io.temporal.client.schedules.ScheduleActionStartWorkflow;
import io.temporal.client.schedules.ScheduleAlreadyRunningException;
import io.temporal.client.schedules.ScheduleCalendarSpec;
import io.temporal.client.schedules.ScheduleClient;
import io.temporal.client.schedules.ScheduleHandle;
import io.temporal.client.schedules.ScheduleIntervalSpec;
import io.temporal.client.schedules.ScheduleOptions;
import io.temporal.client.schedules.SchedulePolicy;
import io.temporal.client.schedules.ScheduleRange;
import io.temporal.client.schedules.ScheduleSpec;
import io.temporal.client.schedules.ScheduleState;
import io.temporal.client.schedules.ScheduleUpdate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Synchronizes {@code assistant_schedules} rows into Temporal Native Schedules using
 * {@link ScheduleClient}, driven by Debezium CDC Outbox {@code assistant.schedule.sync} events.
 */
public final class TemporalScheduleManager implements ScheduleSyncPort {

    private static final Logger log = LoggerFactory.getLogger(TemporalScheduleManager.class);

    private final ScheduleClient scheduleClient;
    private final AssistantScheduleRepository scheduleRepo;

    public TemporalScheduleManager(ScheduleClient scheduleClient, AssistantScheduleRepository scheduleRepo) {
        this.scheduleClient = DomainPreconditions.requireNonNull(scheduleClient, "scheduleClient");
        this.scheduleRepo = DomainPreconditions.requireNonNull(scheduleRepo, "scheduleRepo");
    }

    public static String temporalScheduleId(UUID userId, UUID scheduleId) {
        return "assistant-schedule:" + userId + ":" + scheduleId;
    }

    @Override
    public void syncSchedule(UUID userId, UUID assistantId, UUID scheduleId, String action) {
        String temporalId = temporalScheduleId(userId, scheduleId);
        if ("delete".equalsIgnoreCase(action)) {
            deleteSchedule(temporalId);
            return;
        }

        Optional<AssistantSchedule> schedOpt = scheduleRepo.findById(userId, scheduleId);
        if (schedOpt.isEmpty()) {
            deleteSchedule(temporalId);
            return;
        }
        AssistantSchedule entity = schedOpt.get();
        Schedule desired = buildTemporalSchedule(entity, temporalId);

        try {
            scheduleClient.createSchedule(temporalId, desired, ScheduleOptions.newBuilder().build());
            scheduleRepo.updateTemporalScheduleId(userId, scheduleId, temporalId);
            log.info("Created Temporal Native Schedule {} ({})", temporalId, entity.scheduleType());
        } catch (ScheduleAlreadyRunningException exists) {
            ScheduleHandle handle = scheduleClient.getHandle(temporalId);
            handle.update(input -> new ScheduleUpdate(desired));
            scheduleRepo.updateTemporalScheduleId(userId, scheduleId, temporalId);
            log.info("Updated Temporal Native Schedule {} (enabled={})", temporalId, entity.enabled());
        }
    }

    private void deleteSchedule(String temporalId) {
        try {
            scheduleClient.getHandle(temporalId).delete();
            log.info("Deleted Temporal Native Schedule {}", temporalId);
        } catch (StatusRuntimeException ex) {
            if (ex.getStatus().getCode() == Status.Code.NOT_FOUND) {
                log.debug("Temporal Schedule {} already absent on delete", temporalId);
            } else {
                throw ex;
            }
        }
    }

    public static Schedule buildTemporalSchedule(AssistantSchedule entity, String temporalId) {
        ScheduleActionStartWorkflow action = ScheduleActionStartWorkflow.newBuilder()
                .setWorkflowType(ScheduleTriggerWorkflow.class)
                .setArguments(
                        entity.userId().toString(),
                        entity.assistantId().toString(),
                        entity.id().toString())
                .setOptions(WorkflowOptions.newBuilder()
                        .setWorkflowId("schedule-fire:" + entity.id())
                        .setTaskQueue(AssistantWorkflowIds.TASK_QUEUE)
                        .build())
                .build();

        ScheduleSpec.Builder specBuilder = ScheduleSpec.newBuilder()
                .setTimeZoneName(entity.timezone());

        ScheduleState.Builder stateBuilder = ScheduleState.newBuilder()
                .setPaused(!entity.enabled())
                .setNote("Assistant schedule: " + entity.name());

        switch (entity.scheduleType()) {
            case CRON -> specBuilder.setCronExpressions(List.of(entity.cronExpr()));
            case INTERVAL -> {
                int minutes = entity.intervalMinutes() == null ? 60 : Math.max(1, entity.intervalMinutes());
                specBuilder.setIntervals(List.of(new ScheduleIntervalSpec(Duration.ofMinutes(minutes))));
            }
            case ONCE -> {
                Instant target = entity.runAt() == null ? Instant.now().plusSeconds(60) : entity.runAt();
                ZonedDateTime utc = target.atZone(ZoneOffset.UTC);
                specBuilder.setTimeZoneName("UTC")
                        .setCalendars(List.of(ScheduleCalendarSpec.newBuilder()
                                .setYear(List.of(new ScheduleRange(utc.getYear())))
                                .setMonth(List.of(new ScheduleRange(utc.getMonthValue())))
                                .setDayOfMonth(List.of(new ScheduleRange(utc.getDayOfMonth())))
                                .setHour(List.of(new ScheduleRange(utc.getHour())))
                                .setMinutes(List.of(new ScheduleRange(utc.getMinute())))
                                .setSeconds(List.of(new ScheduleRange(utc.getSecond())))
                                .build()));
                stateBuilder.setLimitedAction(true).setRemainingActions(1);
            }
        }

        SchedulePolicy policy = SchedulePolicy.newBuilder()
                .setOverlap(ScheduleOverlapPolicy.SCHEDULE_OVERLAP_POLICY_SKIP)
                .setCatchupWindow(Duration.ofMinutes(5))
                .build();

        return Schedule.newBuilder()
                .setAction(action)
                .setSpec(specBuilder.build())
                .setPolicy(policy)
                .setState(stateBuilder.build())
                .build();
    }
}
