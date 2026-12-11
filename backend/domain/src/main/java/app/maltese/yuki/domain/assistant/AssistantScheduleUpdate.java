package app.maltese.yuki.domain.assistant;

import java.time.Instant;

public record AssistantScheduleUpdate(
        String name,
        String cronExpr,
        Integer intervalMinutes,
        Instant runAt,
        String timezone,
        String promptPayload,
        Boolean enabled
) {
}
