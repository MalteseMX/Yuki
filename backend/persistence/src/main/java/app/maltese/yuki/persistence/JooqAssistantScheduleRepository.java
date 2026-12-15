package app.maltese.yuki.persistence;

import app.maltese.yuki.common.id.UuidV7;
import app.maltese.yuki.domain.assistant.AssistantSchedule;
import app.maltese.yuki.domain.assistant.AssistantScheduleRepository;
import app.maltese.yuki.domain.assistant.AssistantScheduleUpdate;
import app.maltese.yuki.domain.assistant.NewAssistantSchedule;
import app.maltese.yuki.domain.assistant.ScheduleType;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.persistence.jooq.tables.records.AssistantSchedulesRecord;
import org.jooq.DSLContext;

import java.time.Instant;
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
                .set(ASSISTANT_SCHEDULES.ID, UuidV7.next())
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
    public Optional<AssistantSchedule> update(UUID userId, UUID scheduleId, AssistantScheduleUpdate patch) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(scheduleId, "scheduleId");
        DomainPreconditions.requireNonNull(patch, "patch");
        return dsl.transactionResult(cfg -> {
            DSLContext tx = cfg.dsl();
            AssistantSchedulesRecord existing = tx.selectFrom(ASSISTANT_SCHEDULES)
                    .where(ASSISTANT_SCHEDULES.USER_ID.eq(userId)
                            .and(ASSISTANT_SCHEDULES.ID.eq(scheduleId))
                            .and(ASSISTANT_SCHEDULES.DELETED_AT.isNull()))
                    .fetchOne();
            if (existing == null) {
                return Optional.empty();
            }
            OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
            AssistantSchedulesRecord updated = tx.update(ASSISTANT_SCHEDULES)
                    .set(ASSISTANT_SCHEDULES.NAME,
                            patch.name() == null || patch.name().isBlank() ? existing.getName() : patch.name().trim())
                    .set(ASSISTANT_SCHEDULES.CRON_EXPR,
                            patch.cronExpr() == null ? existing.getCronExpr() : patch.cronExpr().trim())
                    .set(ASSISTANT_SCHEDULES.INTERVAL_MINUTES,
                            patch.intervalMinutes() == null ? existing.getIntervalMinutes() : patch.intervalMinutes())
                    .set(ASSISTANT_SCHEDULES.RUN_AT,
                            patch.runAt() == null ? existing.getRunAt() : JooqSupport.toOffsetDateTime(patch.runAt()))
                    .set(ASSISTANT_SCHEDULES.TIMEZONE,
                            patch.timezone() == null || patch.timezone().isBlank()
                                    ? existing.getTimezone()
                                    : patch.timezone().trim())
                    .set(ASSISTANT_SCHEDULES.PROMPT_PAYLOAD,
                            patch.promptPayload() == null ? existing.getPromptPayload() : patch.promptPayload())
                    .set(ASSISTANT_SCHEDULES.ENABLED,
                            patch.enabled() == null ? existing.getEnabled() : patch.enabled())
                    .set(ASSISTANT_SCHEDULES.UPDATED_AT, now)
                    .where(ASSISTANT_SCHEDULES.ID.eq(scheduleId))
                    .returning()
                    .fetchSingle();
            return Optional.of(map(updated));
        });
    }

    @Override
    public boolean updateTemporalScheduleId(UUID userId, UUID scheduleId, String temporalScheduleId) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(scheduleId, "scheduleId");
        return dsl.update(ASSISTANT_SCHEDULES)
                .set(ASSISTANT_SCHEDULES.TEMPORAL_SCHEDULE_ID, temporalScheduleId == null ? "" : temporalScheduleId)
                .set(ASSISTANT_SCHEDULES.UPDATED_AT, OffsetDateTime.now(ZoneOffset.UTC))
                .where(ASSISTANT_SCHEDULES.USER_ID.eq(userId)
                        .and(ASSISTANT_SCHEDULES.ID.eq(scheduleId))
                        .and(ASSISTANT_SCHEDULES.DELETED_AT.isNull()))
                .execute() > 0;
    }

    @Override
    public boolean markTriggered(UUID userId, UUID scheduleId, Instant triggeredAt, boolean disableAfter) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(scheduleId, "scheduleId");
        OffsetDateTime ts = JooqSupport.toOffsetDateTime(triggeredAt == null ? Instant.now() : triggeredAt);
        var stmt = dsl.update(ASSISTANT_SCHEDULES)
                .set(ASSISTANT_SCHEDULES.LAST_TRIGGERED_AT, ts)
                .set(ASSISTANT_SCHEDULES.UPDATED_AT, ts);
        if (disableAfter) {
            stmt = stmt.set(ASSISTANT_SCHEDULES.ENABLED, false);
        }
        return stmt.where(ASSISTANT_SCHEDULES.USER_ID.eq(userId)
                        .and(ASSISTANT_SCHEDULES.ID.eq(scheduleId))
                        .and(ASSISTANT_SCHEDULES.DELETED_AT.isNull()))
                .execute() > 0;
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
