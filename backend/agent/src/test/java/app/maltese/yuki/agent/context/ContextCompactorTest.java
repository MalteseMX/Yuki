package app.maltese.yuki.agent.context;

import app.maltese.yuki.domain.agent.ContextCheckpoint;
import app.maltese.yuki.domain.agent.ContextItem;
import app.maltese.yuki.domain.agent.ContextItemType;
import app.maltese.yuki.domain.agent.ContextRepository;
import app.maltese.yuki.domain.agent.NewContextCheckpoint;
import app.maltese.yuki.domain.agent.NewContextItem;
import app.maltese.yuki.domain.assistant.Assistant;
import app.maltese.yuki.domain.assistant.AssistantMessage;
import app.maltese.yuki.domain.assistant.AssistantRepository;
import app.maltese.yuki.domain.assistant.AssistantUpdate;
import app.maltese.yuki.domain.assistant.NewAssistant;
import app.maltese.yuki.domain.assistant.NewAssistantMessage;
import app.maltese.yuki.domain.llm.LlmClient;
import app.maltese.yuki.domain.llm.LlmInputItem;
import app.maltese.yuki.domain.llm.LlmRequest;
import app.maltese.yuki.domain.llm.LlmResponse;
import app.maltese.yuki.domain.shared.RawJson;
import app.maltese.yuki.domain.shared.TokenUsage;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class ContextCompactorTest {

    @Test
    void compactorPreservesToolCallPairsSkipsEncryptedReasoningAndAdvancesEpoch() {
        UUID userId = UUID.randomUUID();
        UUID assistantId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        ContextItemCodec codec = new ContextItemCodec(null);

        InMemoryContextRepo contextRepo = new InMemoryContextRepo();
        InMemoryAssistantRepo assistantRepo = new InMemoryAssistantRepo(userId, assistantId);
        AtomicReference<LlmRequest> capturedReq = new AtomicReference<>();

        LlmClient mockLlm = (req, listener) -> {
            capturedReq.set(req);
            return new LlmResponse(
                    "resp_compact_1",
                    List.of(LlmInputItem.assistantText("msg_c", "## Summary\nUser asked about week plan.")),
                    new TokenUsage(300, 0, 50, 0),
                    10,
                    20);
        };

        List<ContextItem> epoch1 = contextRepo.appendItems(List.of(
                item(userId, assistantId, 1, 1, ContextItemType.USER_MESSAGE, codec.encode(LlmInputItem.userText("Old question")), 500),
                item(userId, assistantId, 1, 1, ContextItemType.REASONING, codec.encode(LlmInputItem.reasoning("r1", "SECRET_CIPHERTEXT_XYZ", List.of("secret"))), 300),
                item(userId, assistantId, 1, 1, ContextItemType.ASSISTANT_MESSAGE, codec.encode(LlmInputItem.assistantText("a1", "Old answer")), 500),
                item(userId, assistantId, 1, 2, ContextItemType.USER_MESSAGE, codec.encode(LlmInputItem.userText("Now run tool")), 200),
                item(userId, assistantId, 1, 2, ContextItemType.REASONING, codec.encode(LlmInputItem.reasoning("r2", "KEEP_ME_CIPHER", List.of("plan tool"))), 100),
                item(userId, assistantId, 1, 2, ContextItemType.FUNCTION_CALL, codec.encode(LlmInputItem.functionCall("fc1", "call_1", "workspace_read", "{\"path\":\"a.md\"}")), 100),
                item(userId, assistantId, 1, 2, ContextItemType.FUNCTION_CALL_OUTPUT, codec.encode(LlmInputItem.functionCallOutput("call_1", "file content")), 300)
        ));

        ContextAssembler assembler = new ContextAssembler(contextRepo, codec, null);
        AssembledContext assembled = assembler.assemble(userId, assistantId, 1);

        ContextCompactor compactor = new ContextCompactor(mockLlm, contextRepo, assistantRepo, null, codec);

        assertThat(compactor.compactIfNeeded(assistantRepo.current, assembled, runId, 2, 10_000, 0.80, false)).isEmpty();

        CompactionResult result = compactor.compactIfNeeded(
                assistantRepo.current, assembled, runId, 2, 2_500, 0.80, false).orElseThrow();

        assertThat(result.oldEpoch()).isEqualTo(1);
        assertThat(result.newEpoch()).isEqualTo(2);
        assertThat(result.retainedItems()).isGreaterThanOrEqualTo(3);
        assertThat(result.summarizedItems() + result.retainedItems()).isEqualTo(epoch1.size());

        LlmRequest req = capturedReq.get();
        assertThat(req.billable()).isFalse();
        assertThat(req.billingSource()).isEqualTo("compact");
        assertThat(req.input().get(0).content().get(0).text())
                .contains("Old question")
                .doesNotContain("SECRET_CIPHERTEXT_XYZ");

        assertThat(assistantRepo.current.currentEpoch()).isEqualTo(2);
        assertThat(contextRepo.findCheckpoint(assistantId, 2)).isPresent();
        List<ContextItem> epoch2 = contextRepo.listEpochItems(assistantId, 2);
        assertThat(epoch2).extracting(ContextItem::itemType)
                .containsSubsequence(ContextItemType.REASONING, ContextItemType.FUNCTION_CALL, ContextItemType.FUNCTION_CALL_OUTPUT);
    }

    @Test
    void compactorStripsStaleSystemRemindersAndLeavesNoDirtyRowsWhenAdvanceEpochFails() {
        UUID userId = UUID.randomUUID();
        UUID assistantId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        ContextItemCodec codec = new ContextItemCodec(null);

        InMemoryContextRepo contextRepo = new InMemoryContextRepo();
        InMemoryAssistantRepo assistantRepo = new InMemoryAssistantRepo(userId, assistantId);
        // Simulate epoch already advanced concurrently before compactor commits
        assistantRepo.current = new Assistant(
                assistantId, userId, "Yuki", null, "", "", "gpt-5.2",
                RawJson.EMPTY_OBJECT, RawJson.EMPTY_OBJECT,
                2L, 2L, 0, 2, 0L, false, false, Instant.now(), Instant.now(), Instant.now());

        LlmClient mockLlm = (req, listener) -> new LlmResponse(
                "resp_compact_2",
                List.of(LlmInputItem.assistantText("msg_c2", "## Summary")),
                new TokenUsage(100, 0, 20, 0), 5, 10);

        contextRepo.appendItems(List.of(
                item(userId, assistantId, 1, 1, ContextItemType.USER_MESSAGE, codec.encode(LlmInputItem.userText("Turn 1")), 600),
                item(userId, assistantId, 1, 2, ContextItemType.SYSTEM_REMINDER, codec.encode(LlmInputItem.userText("<system_reminder>old</system_reminder>")), 200),
                item(userId, assistantId, 1, 2, ContextItemType.USER_MESSAGE, codec.encode(LlmInputItem.userText("Turn 2")), 300)));

        ContextAssembler assembler = new ContextAssembler(contextRepo, codec, null);
        AssembledContext assembled = assembler.assemble(userId, assistantId, 1);

        Assistant staleAssistantSnapshot = new Assistant(
                assistantId, userId, "Yuki", null, "", "", "gpt-5.2",
                RawJson.EMPTY_OBJECT, RawJson.EMPTY_OBJECT,
                2L, 2L, 0, 1, 0L, false, false, Instant.now(), Instant.now(), Instant.now());

        ContextCompactor compactor = new ContextCompactor(mockLlm, contextRepo, assistantRepo, null, codec);
        assertThat(compactor.compactIfNeeded(staleAssistantSnapshot, assembled, runId, 2, 1_000, 0.80, false)).isEmpty();
        assertThat(contextRepo.findCheckpoint(assistantId, 2)).isEmpty();
        assertThat(contextRepo.listEpochItems(assistantId, 2)).isEmpty();
    }

    private static NewContextItem item(
            UUID userId, UUID assistantId, int epoch, int step, ContextItemType type, String json, int tokens) {
        return new NewContextItem(userId, assistantId, null, epoch, step, type, null, null, json, "", tokens);
    }

    private static final class InMemoryContextRepo implements ContextRepository {
        private final AtomicInteger seq = new AtomicInteger(1);
        private final Map<String, ContextCheckpoint> checkpoints = new HashMap<>();
        private final List<ContextItem> items = new ArrayList<>();

        @Override
        public Optional<ContextCheckpoint> findCheckpoint(UUID assistantId, int epoch) {
            return Optional.ofNullable(checkpoints.get(assistantId + ":" + epoch));
        }

        @Override
        public ContextCheckpoint saveCheckpoint(NewContextCheckpoint cp) {
            ContextCheckpoint saved = new ContextCheckpoint(
                    seq.getAndIncrement(), cp.userId(), cp.assistantId(), cp.epoch(),
                    cp.summaryText(), cp.coreBaselineSnapshot(), cp.baselineCoreRev(),
                    cp.coversUntilItemId(), cp.coversUntilSeq(), cp.tokenCount(), Instant.now());
            checkpoints.put(cp.assistantId() + ":" + cp.epoch(), saved);
            return saved;
        }

        @Override
        public List<ContextItem> appendItems(List<NewContextItem> newItems) {
            List<ContextItem> added = new ArrayList<>();
            for (NewContextItem n : newItems) {
                ContextItem ci = new ContextItem(
                        seq.getAndIncrement(), n.userId(), n.assistantId(), n.runId(),
                        n.epoch(), n.stepNo(), n.itemType(), n.refMessageId(), n.coreRevInjected(),
                        n.payloadJson(), n.searchText(), n.tokenCount(), Instant.now());
                items.add(ci);
                added.add(ci);
            }
            return added;
        }

        @Override
        public List<ContextItem> listEpochItems(UUID assistantId, int epoch) {
            return items.stream()
                    .filter(i -> i.assistantId().equals(assistantId) && i.epoch() == epoch)
                    .toList();
        }

        @Override
        public int sumEpochTokens(UUID assistantId, int epoch) {
            return listEpochItems(assistantId, epoch).stream().mapToInt(ContextItem::tokenCount).sum();
        }
    }

    private static final class InMemoryAssistantRepo implements AssistantRepository {
        Assistant current;

        InMemoryAssistantRepo(UUID userId, UUID assistantId) {
            Instant now = Instant.now();
            this.current = new Assistant(
                    assistantId, userId, "Yuki", null, "", "", "gpt-5.2",
                    RawJson.EMPTY_OBJECT, RawJson.EMPTY_OBJECT,
                    2L, 2L, 0, 1, 0L, false, false, now, now, now);
        }

        @Override
        public Assistant create(NewAssistant assistant) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<Assistant> findById(UUID userId, UUID assistantId) {
            return Optional.of(current);
        }

        @Override
        public List<Assistant> listByUser(UUID userId, Boolean archived) {
            return List.of(current);
        }

        @Override
        public Optional<Assistant> update(UUID userId, UUID assistantId, AssistantUpdate patch) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean softDelete(UUID userId, UUID assistantId) {
            return false;
        }

        @Override
        public AssistantMessage appendMessage(NewAssistantMessage message) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<AssistantMessage> attachMessageRunId(UUID messageId, UUID runId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<AssistantMessage> listMessagesAfterSeq(UUID userId, UUID assistantId, long afterSeq, int limit) {
            return List.of();
        }

        @Override
        public List<AssistantMessage> listMessagesBeforeSeq(UUID userId, UUID assistantId, long beforeSeq, int limit) {
            return List.of();
        }

        @Override
        public Optional<Assistant> markRead(UUID userId, UUID assistantId, long lastReadSeq) {
            return Optional.of(current);
        }

        @Override
        public boolean advanceEpoch(UUID userId, UUID assistantId, int expectedEpoch, int newEpoch) {
            if (current.currentEpoch() != expectedEpoch) {
                return false;
            }
            current = new Assistant(
                    current.id(), current.userId(), current.name(), current.avatarAssetId(),
                    current.bio(), current.systemPrompt(), current.modelName(),
                    current.modelConfig(), current.toolConfig(),
                    current.lastSeq(), current.lastReadSeq(), current.unreadCount(),
                    newEpoch, current.coreMemoryRev(), current.pinned(), current.archived(),
                    current.lastMessageAt(), current.createdAt(), Instant.now());
            return true;
        }
    }
}
