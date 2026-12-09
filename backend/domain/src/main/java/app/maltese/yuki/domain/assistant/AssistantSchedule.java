package app.maltese.yuki.domain.assistant;

import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.time.Instant;
import java.util.UUID;

public record AssistantSchedule(
        UUID id,
        UUID userId,
        UUID assistantId,
        String name,
        ScheduleType scheduleType,
        String cronExpr,
        Integer intervalMinutes,
        Instant runAt,
        String timezone,
        String promptPayload,
        boolean enabled,
        String temporalScheduleId,
        Instant lastTriggeredAt,
        Instant createdAt,
        Instant updatedAt
) {

    public AssistantSchedule {
        DomainPreconditions.requireNonNull(id, "id");
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        DomainPreconditions.requireNonBlank(name, "name");
        DomainPreconditions.requireNonNull(scheduleType, "scheduleType");
        cronExpr = cronExpr == null ? "" : cronExpr;
        timezone = (timezone == null || timezone.isBlank()) ? "Asia/Shanghai" : timezone.trim();
        DomainPreconditions.requireNonBlank(promptPayload, "promptPayload");
        temporalScheduleId = temporalScheduleId == null ? "" : temporalScheduleId;
        DomainPreconditions.requireNonNull(createdAt, "createdAt");
        DomainPreconditions.requireNonNull(updatedAt, "updatedAt");
    }
}
