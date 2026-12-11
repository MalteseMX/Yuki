package app.maltese.yuki.worker.schedule;

import app.maltese.yuki.agent.context.ContextItemCodec;
import app.maltese.yuki.common.kafka.KafkaTopics;
import app.maltese.yuki.common.redis.RedisKeys;
import app.maltese.yuki.domain.account.DevicePlatform;
import app.maltese.yuki.domain.account.UserDevice;
import app.maltese.yuki.domain.account.UserDeviceRepository;
import app.maltese.yuki.domain.agent.AgentRunRepository;
import app.maltese.yuki.domain.agent.ContextRepository;
import app.maltese.yuki.domain.assistant.Assistant;
import app.maltese.yuki.domain.assistant.AssistantRepository;
import app.maltese.yuki.domain.assistant.AssistantSchedule;
import app.maltese.yuki.domain.assistant.AssistantScheduleRepository;
import app.maltese.yuki.domain.assistant.ScheduleType;
import app.maltese.yuki.domain.memory.EmbeddingPort;
import app.maltese.yuki.domain.memory.EpisodicMemory;
import app.maltese.yuki.domain.memory.EpisodicMemoryRepository;
import app.maltese.yuki.domain.memory.EpochSummaryRepository;
import app.maltese.yuki.domain.shared.JsonObject;
import app.maltese.yuki.memory.ElasticsearchMemoryClient;
import app.maltese.yuki.worker.dispatch.AssistantWorkflowDispatcher;
import app.maltese.yuki.worker.memory.MemoryIndexConsumer;
import app.maltese.yuki.worker.push.PushDeliveryClient;
import app.maltese.yuki.worker.push.PushOutboundConsumer;
import app.maltese.yuki.worker.temporal.AssistantMessageSignal;
import app.maltese.yuki.worker.temporal.AssistantWorkflowIds;
import app.maltese.yuki.worker.temporal.ScheduleTriggerActivitiesImpl;
import app.maltese.yuki.worker.temporal.ScheduleTriggerWorkflow;
import app.maltese.yuki.worker.temporal.ScheduleTriggerWorkflowImpl;
import io.temporal.client.WorkflowOptions;
import io.temporal.client.schedules.Schedule;
import io.temporal.client.schedules.ScheduleClient;
import io.temporal.client.schedules.ScheduleHandle;
import io.temporal.client.schedules.ScheduleOptions;
import io.temporal.testing.TestWorkflowEnvironment;
import io.temporal.worker.Worker;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WorkerPhase5ConsumersAndScheduleTest {

    @Test
    void temporalScheduleManagerBuildsAndSyncsCronIntervalAndOnceSchedules() {
        UUID uid = UUID.randomUUID();
        UUID aid = UUID.randomUUID();
        UUID sid = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-16T12:00:00Z");

        ScheduleClient scheduleClient = mock(ScheduleClient.class);
        ScheduleHandle handle = mock(ScheduleHandle.class);
        when(scheduleClient.getHandle(any())).thenReturn(handle);
        AssistantScheduleRepository repo = mock(AssistantScheduleRepository.class);

        AssistantSchedule cronSched = new AssistantSchedule(
                sid, uid, aid, "Morning Brief", ScheduleType.CRON, "0 9 * * *",
                null, null, "Asia/Shanghai", "Check news", true, "", null, now, now);
        when(repo.findById(uid, sid)).thenReturn(Optional.of(cronSched));

        TemporalScheduleManager manager = new TemporalScheduleManager(scheduleClient, repo);
        manager.syncSchedule(uid, aid, sid, "upsert");

        String expectedId = TemporalScheduleManager.temporalScheduleId(uid, sid);
        verify(scheduleClient).createSchedule(eq(expectedId), any(Schedule.class), any(ScheduleOptions.class));
        verify(repo).updateTemporalScheduleId(uid, sid, expectedId);

        // Verify ONCE schedule builds single-action calendar spec
        AssistantSchedule onceSched = new AssistantSchedule(
                sid, uid, aid, "Reminder", ScheduleType.ONCE, "", null,
                now.plusSeconds(3600), "UTC", "Call dentist", true, "", null, now, now);
        Schedule builtOnce = TemporalScheduleManager.buildTemporalSchedule(onceSched, expectedId);
        assertThat(builtOnce.getState().isLimitedAction()).isTrue();
        assertThat(builtOnce.getState().getRemainingActions()).isEqualTo(1L);
        assertThat(builtOnce.getSpec().getCalendars()).hasSize(1);

        // Delete removes Temporal schedule
        manager.syncSchedule(uid, aid, sid, "delete");
        verify(handle).delete();
    }

    @Test
    void scheduleTriggerWorkflowFiresActivityAndSignalsAssistantLoop() {
        UUID uid = UUID.randomUUID();
        UUID aid = UUID.randomUUID();
        UUID sid = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-16T12:00:00Z");

        AssistantScheduleRepository schedules = mock(AssistantScheduleRepository.class);
        AssistantRepository assistants = mock(AssistantRepository.class);
        AgentRunRepository runs = mock(AgentRunRepository.class);
        ContextRepository contexts = mock(ContextRepository.class);
        AssistantWorkflowDispatcher dispatcher = mock(AssistantWorkflowDispatcher.class);

        when(schedules.findById(uid, sid)).thenReturn(Optional.of(new AssistantSchedule(
                sid, uid, aid, "Once Reminder", ScheduleType.ONCE, "", null,
                now, "UTC", "Remind me to stretch", true, "sched-1", null, now, now)));
        when(assistants.findById(uid, aid)).thenReturn(Optional.of(new Assistant(
                aid, uid, "Yuki", null, "", "", "gpt-5.2",
                JsonObject.EMPTY_OBJECT, JsonObject.EMPTY_OBJECT, 0, 0, 0, 1, 0, false, false, now, now, now)));

        try (TestWorkflowEnvironment env = TestWorkflowEnvironment.newInstance()) {
            Worker worker = env.newWorker(AssistantWorkflowIds.TASK_QUEUE);
            worker.registerWorkflowImplementationTypes(ScheduleTriggerWorkflowImpl.class);
            worker.registerActivitiesImplementations(new ScheduleTriggerActivitiesImpl(
                    schedules, assistants, runs, contexts, dispatcher,
                    new ContextItemCodec(new ObjectMapper()), Clock.fixed(now, ZoneOffset.UTC)));
            env.start();

            ScheduleTriggerWorkflow wf = env.getWorkflowClient().newWorkflowStub(
                    ScheduleTriggerWorkflow.class,
                    WorkflowOptions.newBuilder()
                            .setWorkflowId("schedule-fire-test:" + sid)
                            .setTaskQueue(AssistantWorkflowIds.TASK_QUEUE)
                            .build());
            wf.fire(uid.toString(), aid.toString(), sid.toString());
        }

        verify(schedules).markTriggered(uid, sid, now, true);
        ArgumentCaptor<AssistantMessageSignal> sigCap = ArgumentCaptor.forClass(AssistantMessageSignal.class);
        verify(dispatcher).signalWithStartMessage(eq(uid), eq(aid), sigCap.capture());
        assertThat(sigCap.getValue().triggerType).isEqualTo("schedule");
        assertThat(sigCap.getValue().text).isEqualTo("Remind me to stretch");
    }

    @SuppressWarnings("unchecked")
    @Test
    void memoryIndexConsumerAndPushOutboundConsumerProcessAndDeduplicate() throws Exception {
        UUID uid = UUID.randomUUID();
        UUID aid = UUID.randomUUID();
        UUID memId = UUID.randomUUID();
        UUID evt1 = UUID.randomUUID();
        UUID evt2 = UUID.randomUUID();
        Instant now = Instant.now();

        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        RedisKeys keys = RedisKeys.of("test");
        KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);

        // 1. MemoryIndexConsumer
        ElasticsearchMemoryClient es = mock(ElasticsearchMemoryClient.class);
        EmbeddingPort emb = text -> Optional.of(new float[]{0.5f, 0.5f});
        EpisodicMemoryRepository epRepo = mock(EpisodicMemoryRepository.class);
        EpochSummaryRepository sumRepo = mock(EpochSummaryRepository.class);
        EpisodicMemory mem = new EpisodicMemory(memId, uid, aid, null, "Likes matcha", List.of("drink"), 4, null, null, now, now);
        when(epRepo.findById(uid, memId)).thenReturn(Optional.of(mem));
        when(valueOps.setIfAbsent(eq(keys.dispatchDedup(evt1)), eq("1"), any(Duration.class))).thenReturn(true, false);

        MemoryIndexConsumer memConsumer = new MemoryIndexConsumer(
                es, emb, epRepo, sumRepo, redis, keys, kafka, new ObjectMapper());
        ConsumerRecord<String, String> memRec = new ConsumerRecord<>(
                KafkaTopics.MEMORY_INDEX, 0, 1L, aid.toString(),
                "{\"docType\":\"episodic\",\"userId\":\"" + uid + "\",\"assistantId\":\"" + aid + "\",\"memoryId\":\"" + memId + "\"}");
        memRec.headers().add("id", evt1.toString().getBytes(StandardCharsets.UTF_8));
        memRec.headers().add("eventType", "memory.index.upsert".getBytes(StandardCharsets.UTF_8));

        memConsumer.onRecord(memRec);
        memConsumer.onRecord(memRec); // deduped
        verify(es, times(1)).upsertEpisodic(eq(mem), any(float[].class));

        // 2. PushOutboundConsumer
        UserDeviceRepository devices = mock(UserDeviceRepository.class);
        AssistantRepository assistants = mock(AssistantRepository.class);
        PushDeliveryClient pushClient = mock(PushDeliveryClient.class);
        when(devices.listByUser(uid)).thenReturn(List.of(
                new UserDevice(UUID.randomUUID(), uid, "ios-1", DevicePlatform.IOS, "ExponentPushToken[abc]", now, now)));
        when(assistants.findById(uid, aid)).thenReturn(Optional.of(new Assistant(
                aid, uid, "Yuki", null, "", "", "gpt-5.2",
                JsonObject.EMPTY_OBJECT, JsonObject.EMPTY_OBJECT, 0, 0, 0, 1, 0, false, false, now, now, now)));
        when(valueOps.setIfAbsent(eq(keys.dispatchDedup(evt2)), eq("1"), any(Duration.class))).thenReturn(true);

        PushOutboundConsumer pushConsumer = new PushOutboundConsumer(
                devices, assistants, pushClient, redis, keys, kafka, new ObjectMapper());
        ConsumerRecord<String, String> pushRec = new ConsumerRecord<>(
                KafkaTopics.PUSH_OUTBOUND, 0, 1L, uid.toString(),
                "{\"userId\":\"" + uid + "\",\"assistantId\":\"" + aid + "\",\"messageId\":\"" + UUID.randomUUID() + "\",\"preview\":\"Hello!\"}");
        pushRec.headers().add("id", evt2.toString().getBytes(StandardCharsets.UTF_8));

        pushConsumer.onRecord(pushRec);
        verify(pushClient, times(1)).sendBatch(eq(List.of("ExponentPushToken[abc]")), eq("Yuki"), eq("Hello!"), any(Map.class));
    }
}
