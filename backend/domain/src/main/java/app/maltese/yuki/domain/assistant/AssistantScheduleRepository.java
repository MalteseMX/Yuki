package app.maltese.yuki.domain.assistant;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AssistantScheduleRepository {

    AssistantSchedule create(NewAssistantSchedule schedule);

    Optional<AssistantSchedule> findById(UUID userId, UUID scheduleId);

    List<AssistantSchedule> listByUser(UUID userId);

    List<AssistantSchedule> listByAssistant(UUID userId, UUID assistantId);

    Optional<AssistantSchedule> update(UUID userId, UUID scheduleId, AssistantScheduleUpdate patch);

    boolean updateTemporalScheduleId(UUID userId, UUID scheduleId, String temporalScheduleId);

    boolean markTriggered(UUID userId, UUID scheduleId, Instant triggeredAt, boolean disableAfter);

    boolean softDelete(UUID userId, UUID scheduleId);
}
