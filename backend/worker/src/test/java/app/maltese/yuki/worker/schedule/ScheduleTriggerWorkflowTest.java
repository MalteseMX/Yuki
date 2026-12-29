package app.maltese.yuki.worker.schedule;

import app.maltese.yuki.agent.context.ContextItemCodec;
import app.maltese.yuki.domain.agent.AgentRunRepository;
import app.maltese.yuki.domain.agent.ContextRepository;
import app.maltese.yuki.domain.assistant.Assistant;
import app.maltese.yuki.domain.assistant.AssistantRepository;
import app.maltese.yuki.domain.assistant.AssistantSchedule;
import app.maltese.yuki.domain.assistant.AssistantScheduleRepository;
import app.maltese.yuki.domain.assistant.ScheduleType;
import app.maltese.yuki.domain.shared.JsonObject;
import app.maltese.yuki.worker.dispatch.AssistantWorkflowDispatcher;
import app.maltese.yuki.worker.temporal.AssistantMessageSignal;
import app.maltese.yuki.worker.temporal.AssistantWorkflowIds;
import app.maltese.yuki.worker.temporal.ScheduleTriggerActivitiesImpl;
import app.maltese.yuki.worker.temporal.ScheduleTriggerWorkflow;
import app.maltese.yuki.worker.temporal.ScheduleTriggerWorkflowImpl;
import io.temporal.client.WorkflowOptions;
import io.temporal.testing.TestWorkflowEnvironment;
import io.temporal.worker.Worker;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ScheduleTriggerWorkflowTest {

    @Test
    void firesActivityMarksScheduleTriggeredAndSignalsAssistantLoop() {
        UUID userId = UUID.randomUUID();
        UUID assistantId = UUID.randomUUID();
        UUID scheduleId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-16T12:00:00Z");

        AssistantScheduleRepository schedules = mock(AssistantScheduleRepository.class);
        AssistantRepository assistants = mock(AssistantRepository.class);
        AgentRunRepository runs = mock(AgentRunRepository.class);
        ContextRepository contexts = mock(ContextRepository.class);
        AssistantWorkflowDispatcher dispatcher = mock(AssistantWorkflowDispatcher.class);

        when(schedules.findById(userId, scheduleId)).thenReturn(Optional.of(new AssistantSchedule(
                scheduleId, userId, assistantId, "Once Reminder", ScheduleType.ONCE, "", null,
                now, "UTC", "Remind me to stretch", true, "sched-1", null, now, now)));
        when(assistants.findById(userId, assistantId)).thenReturn(Optional.of(new Assistant(
                assistantId, userId, "Yuki", null, "", "", "gpt-5.2",
                JsonObject.EMPTY_OBJECT, JsonObject.EMPTY_OBJECT, 0, 0, 0, 1, 0, false, false, now, now, now)));

        try (TestWorkflowEnvironment env = TestWorkflowEnvironment.newInstance()) {
            Worker worker = env.newWorker(AssistantWorkflowIds.TASK_QUEUE);
            worker.registerWorkflowImplementationTypes(ScheduleTriggerWorkflowImpl.class);
            worker.registerActivitiesImplementations(new ScheduleTriggerActivitiesImpl(
                    schedules, assistants, runs, contexts, dispatcher,
                    new ContextItemCodec(new ObjectMapper()), Clock.fixed(now, ZoneOffset.UTC)));
            env.start();

            ScheduleTriggerWorkflow workflow = env.getWorkflowClient().newWorkflowStub(
                    ScheduleTriggerWorkflow.class,
                    WorkflowOptions.newBuilder()
                            .setWorkflowId("schedule-fire-test:" + scheduleId)
                            .setTaskQueue(AssistantWorkflowIds.TASK_QUEUE)
                            .build());
            workflow.fire(userId.toString(), assistantId.toString(), scheduleId.toString());
        }

        verify(schedules).markTriggered(userId, scheduleId, now, true);
        ArgumentCaptor<AssistantMessageSignal> signalCaptor = ArgumentCaptor.forClass(AssistantMessageSignal.class);
        verify(dispatcher).signalWithStartMessage(eq(userId), eq(assistantId), signalCaptor.capture());
        assertThat(signalCaptor.getValue().triggerType).isEqualTo("schedule");
        assertThat(signalCaptor.getValue().text).isEqualTo("Remind me to stretch");
    }
}
