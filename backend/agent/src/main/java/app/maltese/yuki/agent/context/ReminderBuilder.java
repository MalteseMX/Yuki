package app.maltese.yuki.agent.context;

import app.maltese.yuki.common.text.TokenEstimator;
import app.maltese.yuki.domain.agent.CoreMemoryDelta;
import app.maltese.yuki.domain.agent.CoreMemoryDeltaProvider;
import app.maltese.yuki.domain.llm.LlmInputItem;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.PlatformLimits;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Optional;

/**
 * Builds a compact {@code <system_reminder>} carrying local user time, incremental
 * per-assistant L1 Core Memory delta, schedule trigger context, mid-loop steering messages,
 * and soft step-limit warnings (Platform Invariants #5 and #6).
 */
public final class ReminderBuilder {

    private static final ZoneId DEFAULT_ZONE = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter LOCAL_TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss z (EEE)");

    private final CoreMemoryDeltaProvider coreMemoryDeltaProvider;

    public ReminderBuilder(CoreMemoryDeltaProvider coreMemoryDeltaProvider) {
        this.coreMemoryDeltaProvider = coreMemoryDeltaProvider == null
                ? CoreMemoryDeltaProvider.empty()
                : coreMemoryDeltaProvider;
    }

    public ReminderOutput build(ReminderInput input) {
        DomainPreconditions.requireNonNull(input, "input");

        ZoneId zone = parseZone(input.timezone());
        ZonedDateTime localNow = input.now().atZone(zone);

        StringBuilder sb = new StringBuilder();
        sb.append("<system_reminder>\n");
        sb.append("Current local time: ").append(LOCAL_TIME_FMT.format(localNow)).append('\n');

        Long injectedCoreRev = null;
        Optional<CoreMemoryDelta> maybeDelta = coreMemoryDeltaProvider.loadDelta(
                input.userId(), input.assistantId(), input.lastInjectedCoreRev());
        if (maybeDelta.isPresent()) {
            CoreMemoryDelta delta = maybeDelta.get();
            if (delta.hasContent()) {
                String tag = delta.baseline() ? "core_memory_baseline" : "core_memory_delta";
                sb.append('<').append(tag)
                        .append(" from_rev=\"").append(delta.fromRev())
                        .append("\" to_rev=\"").append(delta.toRev()).append("\">\n");
                sb.append(delta.renderedText().trim()).append('\n');
                sb.append("</").append(tag).append(">\n");
            }
            if (delta.toRev() > input.lastInjectedCoreRev()) {
                injectedCoreRev = delta.toRev();
            }
        }

        if (!input.scheduleNotice().isBlank()) {
            sb.append("<schedule_trigger>\n")
                    .append(input.scheduleNotice()).append('\n')
                    .append("</schedule_trigger>\n");
        }

        if (input.browserTakeoverActive()) {
            sb.append("<browser_control owner=\"user\">\n");
            sb.append("The user has interrupted and currently holds manual control of the browser. "
                    + "Do NOT call any browser_* tools while control is with the user. "
                    + "Pause browser automation immediately, briefly acknowledge if appropriate, "
                    + "and wait until the user hands control back.\n");
            sb.append("</browser_control>\n");
        }

        if (!input.steeringMessages().isEmpty()) {
            sb.append("<mid_loop_steering>\n");
            sb.append("The user sent follow-up guidance while you were working. Incorporate it before continuing:\n");
            for (String msg : input.steeringMessages()) {
                if (msg != null && !msg.isBlank()) {
                    sb.append("- ").append(msg.trim()).append('\n');
                }
            }
            sb.append("</mid_loop_steering>\n");
        }

        boolean softWarning = input.stepNo() >= input.softWarnStep();
        if (softWarning) {
            int hardCeiling = input.softWarnStep() + PlatformLimits.DEFAULT_HARD_STEP_GRACE;
            sb.append("<step_budget_warning step=\"").append(input.stepNo())
                    .append("\" hard_limit=\"").append(hardCeiling).append("\">\n");
            sb.append("You have reached step ").append(input.stepNo())
                    .append(". Pause to reassess your strategy, avoid redundant tool loops, "
                            + "and deliver a concise summary to the user before step ")
                    .append(hardCeiling).append(".\n");
            sb.append("</step_budget_warning>\n");
        }

        sb.append("</system_reminder>");
        String rendered = sb.toString();
        return new ReminderOutput(
                rendered,
                LlmInputItem.userText(rendered),
                injectedCoreRev,
                TokenEstimator.estimateText(rendered),
                softWarning);
    }

    private static ZoneId parseZone(String timezone) {
        try {
            return ZoneId.of(timezone);
        } catch (RuntimeException ignored) {
            return DEFAULT_ZONE;
        }
    }
}
