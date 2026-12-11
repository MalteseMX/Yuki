package app.maltese.yuki.worker.schedule;

import java.util.UUID;

/**
 * Synchronizes PostgreSQL {@code assistant_schedules} state into Temporal Native Schedules
 * when notified via Debezium CDC Outbox ({@code assistant.schedule.sync}).
 */
public interface ScheduleSyncPort {

    void syncSchedule(UUID userId, UUID assistantId, UUID scheduleId, String action);

    static ScheduleSyncPort noop() {
        return (userId, assistantId, scheduleId, action) -> {
        };
    }
}
