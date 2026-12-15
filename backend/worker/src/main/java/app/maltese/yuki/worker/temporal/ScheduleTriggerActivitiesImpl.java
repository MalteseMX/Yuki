package app.maltese.yuki.worker.temporal;

import app.maltese.yuki.common.id.UuidV7;
import app.maltese.yuki.agent.context.ContextItemCodec;
import app.maltese.yuki.domain.agent.AgentRunRepository;
import app.maltese.yuki.domain.agent.ContextItemType;
import app.maltese.yuki.domain.agent.ContextRepository;
import app.maltese.yuki.domain.agent.NewAgentRun;
import app.maltese.yuki.domain.agent.NewContextItem;
import app.maltese.yuki.domain.agent.TriggerType;
import app.maltese.yuki.domain.assistant.Assistant;
import app.maltese.yuki.domain.assistant.AssistantRepository;
import app.maltese.yuki.domain.assistant.AssistantSchedule;
import app.maltese.yuki.domain.assistant.AssistantScheduleRepository;
import app.maltese.yuki.domain.assistant.ScheduleType;
import app.maltese.yuki.domain.llm.LlmInputItem;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.worker.dispatch.AssistantWorkflowDispatcher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Activity executed when a Temporal Native Schedule fires: re-checks enabled status in PostgreSQL,
 * records {@code last_triggered_at} (disabling {@code once} schedules), creates a scheduled
 * {@code AgentRun}, appends the trigger context item, and atomically {@code SignalWithStart}s
 * the target {@code AssistantLoopWorkflow}.
 */
public final class ScheduleTriggerActivitiesImpl implements ScheduleTriggerActivities {

    private static final Logger log = LoggerFactory.getLogger(ScheduleTriggerActivitiesImpl.class);

    private final AssistantScheduleRepository schedules;
    private final AssistantRepository assistants;
    private final AgentRunRepository runs;
    private final ContextRepository contexts;
    private final AssistantWorkflowDispatcher dispatcher;
    private final ContextItemCodec codec;
    private final Clock clock;

    public ScheduleTriggerActivitiesImpl(
            AssistantScheduleRepository schedules,
            AssistantRepository assistants,
            AgentRunRepository runs,
            ContextRepository contexts,
            AssistantWorkflowDispatcher dispatcher,
            ContextItemCodec codec,
            Clock clock) {
        this.schedules = DomainPreconditions.requireNonNull(schedules, "schedules");
        this.assistants = DomainPreconditions.requireNonNull(assistants, "assistants");
        this.runs = DomainPreconditions.requireNonNull(runs, "runs");
        this.contexts = DomainPreconditions.requireNonNull(contexts, "contexts");
        this.dispatcher = DomainPreconditions.requireNonNull(dispatcher, "dispatcher");
        this.codec = codec == null ? new ContextItemCodec(null) : codec;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    @Override
    public void fireSchedule(String userIdRaw, String assistantIdRaw, String scheduleIdRaw) {
        UUID userId = UUID.fromString(userIdRaw);
        UUID assistantId = UUID.fromString(assistantIdRaw);
        UUID scheduleId = UUID.fromString(scheduleIdRaw);

        Optional<AssistantSchedule> schedOpt = schedules.findById(userId, scheduleId);
        if (schedOpt.isEmpty() || !schedOpt.get().enabled()) {
            log.debug("Skipping disabled or deleted schedule {}", scheduleId);
            return;
        }
        AssistantSchedule schedule = schedOpt.get();

        Optional<Assistant> assistantOpt = assistants.findById(userId, assistantId);
        if (assistantOpt.isEmpty()) {
            log.debug("Skipping schedule {} for deleted assistant {}", scheduleId, assistantId);
            return;
        }
        Assistant assistant = assistantOpt.get();

        boolean disableAfter = schedule.scheduleType() == ScheduleType.ONCE;
        schedules.markTriggered(userId, scheduleId, clock.instant(), disableAfter);

        String notice = "Scheduled task '" + schedule.name() + "' triggered:\n" + schedule.promptPayload();
        UUID runId = UuidV7.next();
        String workflowId = AssistantWorkflowIds.assistantLoop(userId, assistantId);
        runs.create(new NewAgentRun(
                runId, userId, assistantId, runId, null, 0, "main", workflowId, TriggerType.SCHEDULE));

        String ctxPayload = codec.encode(LlmInputItem.userText(notice));
        contexts.appendItems(List.of(new NewContextItem(
                userId,
                assistantId,
                runId,
                assistant.currentEpoch(),
                0,
                ContextItemType.USER_MESSAGE,
                null,
                null,
                ctxPayload,
                notice,
                Math.max(1, (notice.length() + 3) / 4))));

        dispatcher.signalWithStartMessage(userId, assistantId, new AssistantMessageSignal(
                UUID.randomUUID().toString(),
                runId.toString(),
                null,
                schedule.promptPayload(),
                TriggerType.SCHEDULE.wireValue(),
                notice,
                0));
    }
}
