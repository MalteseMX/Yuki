package app.maltese.yuki.api.schedule;

import app.maltese.yuki.common.id.UuidV7;
import app.maltese.yuki.api.error.ApiException;
import app.maltese.yuki.api.error.ErrorCode;
import app.maltese.yuki.common.event.EventType;
import app.maltese.yuki.common.event.SchemaVersion;
import app.maltese.yuki.common.kafka.KafkaPartitionKeys;
import app.maltese.yuki.common.kafka.KafkaTopics;
import app.maltese.yuki.domain.assistant.AssistantRepository;
import app.maltese.yuki.domain.assistant.AssistantSchedule;
import app.maltese.yuki.domain.assistant.AssistantScheduleRepository;
import app.maltese.yuki.domain.assistant.AssistantScheduleUpdate;
import app.maltese.yuki.domain.assistant.NewAssistantSchedule;
import app.maltese.yuki.domain.assistant.ScheduleType;
import app.maltese.yuki.domain.outbox.OutboxEvent;
import app.maltese.yuki.domain.outbox.OutboxRepository;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Manages per-assistant schedules and publishes transactional Debezium Outbox
 * {@code assistant.schedule.sync} events so {@code worker} keeps Temporal Native Schedules
 * strictly synchronized without dual-write drift or DB polling.
 */
public class ScheduleService {

    public record ScheduleView(
            UUID id,
            UUID userId,
            UUID assistantId,
            String name,
            String scheduleType,
            String cronExpr,
            Integer intervalMinutes,
            Instant runAt,
            String timezone,
            String promptPayload,
            boolean enabled,
            Instant lastTriggeredAt,
            Instant createdAt,
            Instant updatedAt
    ) {
        public static ScheduleView from(AssistantSchedule s) {
            return new ScheduleView(
                    s.id(),
                    s.userId(),
                    s.assistantId(),
                    s.name(),
                    s.scheduleType().wireValue(),
                    s.cronExpr().isBlank() ? null : s.cronExpr(),
                    s.intervalMinutes(),
                    s.runAt(),
                    s.timezone(),
                    s.promptPayload(),
                    s.enabled(),
                    s.lastTriggeredAt(),
                    s.createdAt(),
                    s.updatedAt());
        }
    }

    private final AssistantRepository assistants;
    private final AssistantScheduleRepository schedules;
    private final OutboxRepository outbox;
    private final ObjectMapper mapper;
    private final Clock clock;

    public ScheduleService(
            AssistantRepository assistants,
            AssistantScheduleRepository schedules,
            OutboxRepository outbox,
            ObjectMapper mapper,
            Clock clock) {
        this.assistants = DomainPreconditions.requireNonNull(assistants, "assistants");
        this.schedules = DomainPreconditions.requireNonNull(schedules, "schedules");
        this.outbox = DomainPreconditions.requireNonNull(outbox, "outbox");
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    public List<ScheduleView> listAll(UUID userId) {
        return schedules.listByUser(userId).stream().map(ScheduleView::from).toList();
    }

    public List<ScheduleView> listByAssistant(UUID userId, UUID assistantId) {
        requireAssistant(userId, assistantId);
        return schedules.listByAssistant(userId, assistantId).stream().map(ScheduleView::from).toList();
    }

    @Transactional
    public ScheduleView create(
            UUID userId,
            UUID assistantId,
            String name,
            String scheduleTypeRaw,
            String cronExpr,
            Integer intervalMinutes,
            Instant runAt,
            String timezone,
            String promptPayload,
            Boolean enabled) {
        requireAssistant(userId, assistantId);
        if (name == null || name.isBlank()) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "schedule name is required");
        }
        if (promptPayload == null || promptPayload.isBlank()) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "promptPayload is required");
        }
        ScheduleType type = parseScheduleType(scheduleTypeRaw);
        String validTz = validateTimezone(timezone);
        validateScheduleSpec(type, cronExpr, intervalMinutes, runAt);

        AssistantSchedule saved = schedules.create(new NewAssistantSchedule(
                userId,
                assistantId,
                name.trim(),
                type,
                cronExpr == null ? "" : cronExpr.trim(),
                intervalMinutes,
                runAt,
                validTz,
                promptPayload.trim(),
                enabled == null || enabled));

        publishSyncEvent(userId, assistantId, saved.id(), "upsert");
        return ScheduleView.from(saved);
    }

    @Transactional
    public ScheduleView update(
            UUID userId,
            UUID scheduleId,
            String name,
            String cronExpr,
            Integer intervalMinutes,
            Instant runAt,
            String timezone,
            String promptPayload,
            Boolean enabled) {
        AssistantSchedule existing = schedules.findById(userId, scheduleId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "schedule not found"));
        String nextTz = timezone == null || timezone.isBlank() ? existing.timezone() : validateTimezone(timezone);
        String nextCron = cronExpr == null ? existing.cronExpr() : cronExpr.trim();
        Integer nextInterval = intervalMinutes == null ? existing.intervalMinutes() : intervalMinutes;
        Instant nextRunAt = runAt == null ? existing.runAt() : runAt;
        validateScheduleSpec(existing.scheduleType(), nextCron, nextInterval, nextRunAt);

        AssistantSchedule updated = schedules.update(userId, scheduleId, new AssistantScheduleUpdate(
                name, cronExpr, intervalMinutes, runAt, nextTz, promptPayload, enabled))
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "schedule not found"));

        publishSyncEvent(userId, updated.assistantId(), updated.id(), "upsert");
        return ScheduleView.from(updated);
    }

    @Transactional
    public void delete(UUID userId, UUID scheduleId) {
        AssistantSchedule existing = schedules.findById(userId, scheduleId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "schedule not found"));
        if (!schedules.softDelete(userId, scheduleId)) {
            throw new ApiException(ErrorCode.NOT_FOUND, "schedule not found");
        }
        publishSyncEvent(userId, existing.assistantId(), scheduleId, "delete");
    }

    private void publishSyncEvent(UUID userId, UUID assistantId, UUID scheduleId, String action) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("userId", userId.toString());
        payload.put("assistantId", assistantId.toString());
        payload.put("scheduleId", scheduleId.toString());
        payload.put("action", action);

        outbox.publish(new OutboxEvent(
                UuidV7.next(),
                KafkaTopics.AGGREGATE_ASSISTANT_DISPATCH,
                assistantId.toString(),
                KafkaPartitionKeys.forAssistant(assistantId),
                EventType.ASSISTANT_SCHEDULE_SYNC,
                SchemaVersion.V1,
                userId,
                "",
                mapper.writeValueAsString(payload)));
    }

    private void requireAssistant(UUID userId, UUID assistantId) {
        assistants.findById(userId, assistantId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "assistant not found"));
    }

    private static ScheduleType parseScheduleType(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "scheduleType is required");
        }
        try {
            return ScheduleType.fromWire(raw.trim().toLowerCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "invalid scheduleType: " + raw);
        }
    }

    private static String validateTimezone(String tz) {
        String candidate = (tz == null || tz.isBlank()) ? "UTC" : tz.trim();
        try {
            ZoneId.of(candidate);
            return candidate;
        } catch (RuntimeException ex) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "invalid timezone: " + candidate);
        }
    }

    private void validateScheduleSpec(ScheduleType type, String cronExpr, Integer intervalMinutes, Instant runAt) {
        switch (type) {
            case CRON -> {
                if (cronExpr == null || cronExpr.isBlank() || cronExpr.trim().split("\\s+").length < 5) {
                    throw new ApiException(ErrorCode.VALIDATION_ERROR, "valid 5-field cronExpr is required");
                }
            }
            case INTERVAL -> {
                if (intervalMinutes == null || intervalMinutes < 1) {
                    throw new ApiException(ErrorCode.VALIDATION_ERROR, "intervalMinutes must be >= 1");
                }
            }
            case ONCE -> {
                if (runAt == null || !runAt.isAfter(clock.instant())) {
                    throw new ApiException(ErrorCode.VALIDATION_ERROR, "once schedule requires a future run_at timestamp");
                }
            }
        }
    }
}
