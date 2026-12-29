package app.maltese.yuki.agent.context;

import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.PlatformLimits;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record ReminderInput(
        UUID userId,
        UUID assistantId,
        String timezone,
        Instant now,
        int stepNo,
        int softWarnStep,
        long lastInjectedCoreRev,
        List<String> steeringMessages,
        String scheduleNotice,
        boolean browserTakeoverActive
) {

    public ReminderInput(
            UUID userId,
            UUID assistantId,
            String timezone,
            Instant now,
            int stepNo,
            int softWarnStep,
            long lastInjectedCoreRev,
            List<String> steeringMessages,
            String scheduleNotice) {
        this(userId, assistantId, timezone, now, stepNo, softWarnStep, lastInjectedCoreRev,
                steeringMessages, scheduleNotice, false);
    }

    public ReminderInput {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        timezone = (timezone == null || timezone.isBlank()) ? "Asia/Shanghai" : timezone.trim();
        now = now == null ? Instant.now() : now;
        DomainPreconditions.requireNonNegative(stepNo, "stepNo");
        softWarnStep = softWarnStep > 0 ? softWarnStep : PlatformLimits.DEFAULT_SOFT_STEP_WARN;
        DomainPreconditions.requireNonNegative(lastInjectedCoreRev, "lastInjectedCoreRev");
        steeringMessages = steeringMessages == null ? List.of() : List.copyOf(steeringMessages);
        scheduleNotice = scheduleNotice == null ? "" : scheduleNotice.trim();
    }
}
