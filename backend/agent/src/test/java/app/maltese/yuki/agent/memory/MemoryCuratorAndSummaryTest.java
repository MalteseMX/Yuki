package app.maltese.yuki.agent.memory;

import app.maltese.yuki.domain.agent.ContextItem;
import app.maltese.yuki.domain.agent.ContextItemType;
import app.maltese.yuki.domain.agent.ContextRepository;
import app.maltese.yuki.domain.assistant.Assistant;
import app.maltese.yuki.domain.assistant.AssistantRepository;
import app.maltese.yuki.domain.llm.LlmClient;
import app.maltese.yuki.domain.llm.LlmInputItem;
import app.maltese.yuki.domain.llm.LlmResponse;
import app.maltese.yuki.domain.memory.CoreMemoryAuthor;
import app.maltese.yuki.domain.memory.CoreMemoryRepository;
import app.maltese.yuki.domain.memory.EpisodicMemory;
import app.maltese.yuki.domain.memory.EpisodicMemoryRepository;
import app.maltese.yuki.domain.memory.EpochSummary;
import app.maltese.yuki.domain.memory.EpochSummaryRepository;
import app.maltese.yuki.domain.memory.EpochSummaryStatus;
import app.maltese.yuki.domain.memory.NewEpisodicMemory;
import app.maltese.yuki.domain.memory.NewEpochSummaryChunk;
import app.maltese.yuki.domain.outbox.OutboxEvent;
import app.maltese.yuki.domain.outbox.OutboxRepository;
import app.maltese.yuki.domain.shared.JsonObject;
import app.maltese.yuki.domain.shared.TokenUsage;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MemoryCuratorAndSummaryTest {

    @Test
    void curatorExtractsCoreAndEpisodicMemoriesAndPublishesIndexOutbox() {
        UUID uid = UUID.randomUUID();
        UUID aid = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        Instant now = Instant.now();

        LlmClient llm = mock(LlmClient.class);
        AssistantRepository assistants = mock(AssistantRepository.class);
        ContextRepository contexts = mock(ContextRepository.class);
        CoreMemoryRepository coreRepo = mock(CoreMemoryRepository.class);
        EpisodicMemoryRepository episodicRepo = mock(EpisodicMemoryRepository.class);
        OutboxRepository outbox = mock(OutboxRepository.class);

        when(assistants.findById(uid, aid)).thenReturn(Optional.of(new Assistant(
                aid, uid, "Yuki", null, "", "", "gpt-5.2",
                JsonObject.EMPTY_OBJECT, JsonObject.EMPTY_OBJECT,
                1, 1, 0, 1, 0, false, false, now, now, now)));
        when(contexts.listEpochItems(aid, 1)).thenReturn(List.of(
                new ContextItem(1L, uid, aid, runId, 1, 1, ContextItemType.USER_MESSAGE,
                        null, null, "{}", "I prefer Rust and Java 21.", 8, now)));
        when(episodicRepo.listTopTags(uid, aid, 30)).thenReturn(List.of("tech"));
        doAnswer(inv -> {
            inv.<Runnable>getArgument(1).run();
            return null;
        }).when(episodicRepo).withAssistantAdvisoryLock(eq(aid), any(Runnable.class));

        when(episodicRepo.create(any(NewEpisodicMemory.class))).thenAnswer(inv -> {
            NewEpisodicMemory m = inv.getArgument(0);
            return new EpisodicMemory(UUID.randomUUID(), m.userId(), m.assistantId(), m.sourceRunId(),
                    m.content(), m.tags(), m.importance(), m.supersedesId(), null, now, now);
        });

        when(llm.streamResponse(any(), any())).thenReturn(new LlmResponse(
                "resp-1",
                List.of(LlmInputItem.assistantText("m1", """
                        {"coreUpserts":[{"section":"preferences","key":"languages","value":"Java 21 and Rust"}],
                         "episodic":[{"content":"User builds backend in Java 21","tags":["tech","java"],"importance":4}]}
                        """)),
                TokenUsage.ZERO, 10, 50));

        MemoryCurator curator = new MemoryCurator(llm, assistants, contexts, coreRepo, episodicRepo, outbox, new ObjectMapper());
        int count = curator.curateAfterRun(uid, aid, runId);
        assertThat(count).isEqualTo(2);
        verify(coreRepo).upsertEntry(eq(uid), eq(aid), eq("preferences"), eq(null), eq("languages"),
                eq("Java 21 and Rust"), eq(CoreMemoryAuthor.MEMORY_CURATOR), eq(runId), eq(null));
        verify(outbox).publish(any(OutboxEvent.class));
    }

    @Test
    void epochSummaryServiceGeneratesSummaryChunksAndPublishesIndexOutbox() {
        UUID uid = UUID.randomUUID();
        UUID aid = UUID.randomUUID();
        UUID summaryId = UUID.randomUUID();
        Instant now = Instant.now();

        LlmClient llm = mock(LlmClient.class);
        AssistantRepository assistants = mock(AssistantRepository.class);
        ContextRepository contexts = mock(ContextRepository.class);
        EpochSummaryRepository summaryRepo = mock(EpochSummaryRepository.class);
        OutboxRepository outbox = mock(OutboxRepository.class);

        when(assistants.findById(uid, aid)).thenReturn(Optional.of(new Assistant(
                aid, uid, "Yuki", null, "", "", "gpt-5.2",
                JsonObject.EMPTY_OBJECT, JsonObject.EMPTY_OBJECT,
                1, 1, 0, 2, 0, false, false, now, now, now)));
        when(contexts.listEpochItems(aid, 1)).thenReturn(List.of(
                new ContextItem(1L, uid, aid, null, 1, 1, ContextItemType.USER_MESSAGE,
                        null, null, "{}", "Discussed Temporal Schedules.", 6, now)));

        EpochSummary pending = new EpochSummary(summaryId, uid, aid, 1, EpochSummaryStatus.RUNNING,
                "", "", "en", 6, 0, "", 1, "", now, now, null, null, now, now);
        EpochSummary ready = new EpochSummary(summaryId, uid, aid, 1, EpochSummaryStatus.READY,
                "# Decisions\nUse Temporal Schedules", "Decisions Use Temporal Schedules", "en",
                6, 12, "gpt-5.2", 1, "", now, now, now, null, now, now);
        when(summaryRepo.upsertPending(eq(uid), eq(aid), eq(1), anyInt(), any(), any())).thenReturn(pending);
        when(summaryRepo.saveReadyWithChunks(eq(summaryId), anyString(), anyString(), anyString(), anyInt(), anyString(), any()))
                .thenReturn(ready);

        when(llm.streamResponse(any(), any())).thenReturn(new LlmResponse(
                "resp-2",
                List.of(LlmInputItem.assistantText("m2", "# Decisions\nUse Temporal Schedules")),
                TokenUsage.ZERO, 10, 40));

        EpochSummaryService svc = new EpochSummaryService(
                llm, assistants, contexts, summaryRepo,
                (md, lang) -> List.of(new NewEpochSummaryChunk(0, "Decisions", md, md, 12, lang)),
                outbox, new ObjectMapper());

        EpochSummary result = svc.summarizeEpoch(uid, aid, 1).orElseThrow();
        assertThat(result.status()).isEqualTo(EpochSummaryStatus.READY);
        verify(outbox).publish(any(OutboxEvent.class));
    }
}
