package app.maltese.yuki.domain.assistant;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AssistantScheduleRepository {

    AssistantSchedule create(NewAssistantSchedule schedule);

    Optional<AssistantSchedule> findById(UUID userId, UUID scheduleId);

    List<AssistantSchedule> listByUser(UUID userId);

    List<AssistantSchedule> listByAssistant(UUID userId, UUID assistantId);

    boolean softDelete(UUID userId, UUID scheduleId);
}
