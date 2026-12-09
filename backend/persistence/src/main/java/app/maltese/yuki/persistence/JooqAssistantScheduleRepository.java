package app.maltese.yuki.persistence;

import app.maltese.yuki.domain.assistant.AssistantSchedule;
import app.maltese.yuki.domain.assistant.AssistantScheduleRepository;
import app.maltese.yuki.domain.assistant.NewAssistantSchedule;
import app.maltese.yuki.domain.assistant.ScheduleType;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.persistence.jooq.tables.records.AssistantSchedulesRecord;
import org.jooq.DSLContext;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static app.maltese.yuki.persistence.jooq.tables.AssistantSchedules.ASSISTANT_SCHEDULES;

public final class JooqAssistantScheduleRepository implements AssistantScheduleRepository {

    private final DSLContext dsl;

    public JooqAssistantScheduleRepository(DSLContext dsl) {
        this.dsl = DomainPreconditions.requireNonNull(dsl, "dsl");
    }

    @Override
    public AssistantSchedule create(NewAssistantSchedule schedule) {
        DomainPreconditions.requireNonNull(schedule, "schedule");
        AssistantSchedulesRecord record = dsl.insertInto(ASSISTANT_SCHEDULES)
                .set(ASSISTANT_SCHEDULES.USER_ID, schedule.userId())
                .set(ASSISTANT_SCHEDULES.ASSISTANT_ID, schedule.assistantId())
                .set(ASSISTANT_SCHEDULES.NAME, schedule.name().trim())
                .set(ASSISTANT_SCHEDULES.SCHEDULE_TYPE, JooqSupport.wire(schedule.scheduleType()))
                .set(ASSISTANT_SCHEDULES.CRON_EXPR, schedule.cronExpr())
                .set(ASSISTANT_SCHEDULES.INTERVAL_MINUTES, schedule.intervalMinutes())
                .set(ASSISTANT_SCHEDULES.RUN_AT, JooqSupport.toOffsetDateTime(schedule.runAt()))
                .set(ASSISTANT_SCHEDULES.TIMEZONE, schedule.timezone())
                .set(ASSISTANT_SCHEDULES.PROMPT_PAYLOAD, schedule.promptPayload())
                .set(ASSISTANT_SCHEDULES.ENABLED, schedule.enabled())
                .returning()
                .fetchSingle();
        return map(record);
    }

    @Override
    public Optional<AssistantSchedule> findById(UUID userId, UUID scheduleId) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(scheduleId, "scheduleId");
        return dsl.selectFrom(ASSISTANT_SCHEDULES)
                .where(ASSISTANT_SCHEDULES.USER_ID.eq(userId)
                        .and(ASSISTANT_SCHEDULES.ID.eq(scheduleId))
                        .and(ASSISTANT_SCHEDULES.DELETED_AT.isNull()))
                .fetchOptional(JooqAssistantScheduleRepository::map);
    }

    @Override
    public List<AssistantSchedule> listByUser(UUID userId) {
        DomainPreconditions.requireNonNull(userId, "userId");
        return dsl.selectFrom(ASSISTANT_SCHEDULES)
                .where(ASSISTANT_SCHEDULES.USER_ID.eq(userId)
                        .and(ASSISTANT_SCHEDULES.DELETED_AT.isNull()))
                .orderBy(ASSISTANT_SCHEDULES.CREATED_AT.desc())
                .fetch(JooqAssistantScheduleRepository::map);
    }

    @Override
    public List<AssistantSchedule> listByAssistant(UUID userId, UUID assistantId) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        return dsl.selectFrom(ASSISTANT_SCHEDULES)
                .where(ASSISTANT_SCHEDULES.USER_ID.eq(userId)
                        .and(ASSISTANT_SCHEDULES.ASSISTANT_ID.eq(assistantId))
                        .and(ASSISTANT_SCHEDULES.DELETED_AT.isNull()))
                .orderBy(ASSISTANT_SCHEDULES.CREATED_AT.desc())
                .fetch(JooqAssistantScheduleRepository::map);
    }

    @Override
    public boolean softDelete(UUID userId, UUID scheduleId) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(scheduleId, "scheduleId");
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        return dsl.update(ASSISTANT_SCHEDULES)
                .set(ASSISTANT_SCHEDULES.DELETED_AT, now)
                .set(ASSISTANT_SCHEDULES.UPDATED_AT, now)
                .where(ASSISTANT_SCHEDULES.USER_ID.eq(userId)
                        .and(ASSISTANT_SCHEDULES.ID.eq(scheduleId))
                        .and(ASSISTANT_SCHEDULES.DELETED_AT.isNull()))
                .execute() > 0;
    }

    private static AssistantSchedule map(AssistantSchedulesRecord r) {
        return new AssistantSchedule(
                r.getId(),
                r.getUserId(),
                r.getAssistantId(),
                r.getName(),
                JooqSupport.wire(ScheduleType.class, r.getScheduleType()),
                r.getCronExpr(),
                r.getIntervalMinutes(),
                JooqSupport.toInstant(r.getRunAt()),
                r.getTimezone(),
                r.getPromptPayload(),
                Boolean.TRUE.equals(r.getEnabled()),
                r.getTemporalScheduleId(),
                JooqSupport.toInstant(r.getLastTriggeredAt()),
                JooqSupport.toInstant(r.getCreatedAt()),
                JooqSupport.toInstant(r.getUpdatedAt()));
    }
}
