package app.maltese.yuki.agent.context;

import app.maltese.yuki.common.pagination.PageRequest;
import app.maltese.yuki.domain.agent.ContextCheckpoint;
import app.maltese.yuki.domain.agent.ContextItem;
import app.maltese.yuki.domain.agent.ContextItemType;
import app.maltese.yuki.domain.agent.ContextRepository;
import app.maltese.yuki.domain.agent.NewContextCheckpoint;
import app.maltese.yuki.domain.agent.NewContextItem;
import app.maltese.yuki.domain.conversation.Conversation;
import app.maltese.yuki.domain.conversation.ConversationRepository;
import app.maltese.yuki.domain.conversation.Message;
import app.maltese.yuki.domain.conversation.MessageRole;
import app.maltese.yuki.domain.conversation.NewConversation;
import app.maltese.yuki.domain.llm.LlmClient;
import app.maltese.yuki.domain.llm.LlmInputItem;
import app.maltese.yuki.domain.llm.LlmRequest;
import app.maltese.yuki.domain.llm.LlmResponse;
import app.maltese.yuki.domain.shared.JsonObject;
import app.maltese.yuki.domain.shared.ReasoningEffort;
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
        UUID convId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        ContextItemCodec codec = new ContextItemCodec(null);

        InMemoryContextRepo contextRepo = new InMemoryContextRepo();
        InMemoryConversationRepo convRepo = new InMemoryConversationRepo(userId, convId);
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

        // Epoch 1 items:
        // 0: old user message (500 tokens)
        // 1: old opaque reasoning (300 tokens) - must NOT appear in summary prompt
        // 2: old assistant message (500 tokens)
        // 3: recent user message (200 tokens)
        // 4: recent reasoning (100 tokens) -> paired with function_call at 5
        // 5: function_call call_1 (100 tokens)
        // 6: function_call_output call_1 (300 tokens) -> tail 25% of 2000 = 500 -> lands inside tool pair!
        List<ContextItem> epoch1 = contextRepo.appendItems(List.of(
                item(userId, convId, 1, 1, ContextItemType.USER_MESSAGE, codec.encode(LlmInputItem.userText("Old question")), 500),
                item(userId, convId, 1, 1, ContextItemType.REASONING, codec.encode(LlmInputItem.reasoning("r1", "SECRET_CIPHERTEXT_XYZ", List.of("secret"))), 300),
                item(userId, convId, 1, 1, ContextItemType.ASSISTANT_MESSAGE, codec.encode(LlmInputItem.assistantText("a1", "Old answer")), 500),
                item(userId, convId, 1, 2, ContextItemType.USER_MESSAGE, codec.encode(LlmInputItem.userText("Now run tool")), 200),
                item(userId, convId, 1, 2, ContextItemType.REASONING, codec.encode(LlmInputItem.reasoning("r2", "KEEP_ME_CIPHER", List.of("plan tool"))), 100),
                item(userId, convId, 1, 2, ContextItemType.FUNCTION_CALL, codec.encode(LlmInputItem.functionCall("fc1", "call_1", "workspace_read", "{\"path\":\"a.md\"}")), 100),
                item(userId, convId, 1, 2, ContextItemType.FUNCTION_CALL_OUTPUT, codec.encode(LlmInputItem.functionCallOutput("call_1", "file content")), 300)
        ));

        ContextAssembler assembler = new ContextAssembler(contextRepo, codec, null);
        AssembledContext assembled = assembler.assemble(userId, convId, 1);

        ContextCompactor compactor = new ContextCompactor(mockLlm, contextRepo, convRepo, null, codec);

        // Below 80% threshold -> does not compact unless forced.
        assertThat(compactor.compactIfNeeded(convRepo.current, assembled, runId, 2, 10_000, 0.80, false)).isEmpty();

        // Trigger compaction at 80% of 2,500 (= 2,000 == assembled tokens).
        CompactionResult result = compactor.compactIfNeeded(
                convRepo.current, assembled, runId, 2, 2_500, 0.80, false).orElseThrow();

        assertThat(result.oldEpoch()).isEqualTo(1);
        assertThat(result.newEpoch()).isEqualTo(2);
        // Retained items must include the complete reasoning + function_call + function_call_output group!
        assertThat(result.retainedItems()).isGreaterThanOrEqualTo(3);
        assertThat(result.summarizedItems() + result.retainedItems()).isEqualTo(epoch1.size());

        // Verify compact call was non-billable and omitted SECRET_CIPHERTEXT_XYZ.
        LlmRequest req = capturedReq.get();
        assertThat(req.billable()).isFalse();
        assertThat(req.billingSource()).isEqualTo("compact");
        assertThat(req.input().get(0).content().get(0).text())
                .contains("Old question")
                .doesNotContain("SECRET_CIPHERTEXT_XYZ");

        // Verify epoch 2 checkpoint and retained items preserve the function_call / function_call_output pair.
        assertThat(convRepo.current.currentEpoch()).isEqualTo(2);
        assertThat(contextRepo.findCheckpoint(convId, 2)).isPresent();
        List<ContextItem> epoch2 = contextRepo.listEpochItems(convId, 2);
        assertThat(epoch2).extracting(ContextItem::itemType)
                .containsSubsequence(ContextItemType.REASONING, ContextItemType.FUNCTION_CALL, ContextItemType.FUNCTION_CALL_OUTPUT);
    }

    private static NewContextItem item(
            UUID userId, UUID convId, int epoch, int step, ContextItemType type, String json, int tokens) {
        return new NewContextItem(userId, convId, null, epoch, step, type, null, null, json, "", tokens);
    }

    private static final class InMemoryContextRepo implements ContextRepository {
        private final AtomicInteger seq = new AtomicInteger(1);
        private final Map<String, ContextCheckpoint> checkpoints = new HashMap<>();
        private final List<ContextItem> items = new ArrayList<>();

        @Override
        public Optional<ContextCheckpoint> findCheckpoint(UUID conversationId, int epoch) {
            return Optional.ofNullable(checkpoints.get(conversationId + ":" + epoch));
        }

        @Override
        public ContextCheckpoint saveCheckpoint(NewContextCheckpoint cp) {
            ContextCheckpoint saved = new ContextCheckpoint(
                    seq.getAndIncrement(), cp.userId(), cp.conversationId(), cp.epoch(),
                    cp.summaryText(), cp.coreBaselineSnapshot(), cp.baselineCoreRev(),
                    cp.coversUntilItemId(), cp.coversUntilSeq(), cp.tokenCount(), Instant.now());
            checkpoints.put(cp.conversationId() + ":" + cp.epoch(), saved);
            return saved;
        }

        @Override
        public List<ContextItem> appendItems(List<NewContextItem> newItems) {
            List<ContextItem> added = new ArrayList<>();
            for (NewContextItem n : newItems) {
                ContextItem ci = new ContextItem(
                        seq.getAndIncrement(), n.userId(), n.conversationId(), n.runId(),
                        n.epoch(), n.stepNo(), n.itemType(), n.refMessageId(), n.coreRevInjected(),
                        n.payloadJson(), n.searchText(), n.tokenCount(), Instant.now());
                items.add(ci);
                added.add(ci);
            }
            return added;
        }

        @Override
        public List<ContextItem> listEpochItems(UUID conversationId, int epoch) {
            return items.stream()
                    .filter(i -> i.conversationId().equals(conversationId) && i.epoch() == epoch)
                    .toList();
        }

        @Override
        public int sumEpochTokens(UUID conversationId, int epoch) {
            return listEpochItems(conversationId, epoch).stream().mapToInt(ContextItem::tokenCount).sum();
        }
    }

    private static final class InMemoryConversationRepo implements ConversationRepository {
        Conversation current;

        InMemoryConversationRepo(UUID userId, UUID convId) {
            Instant now = Instant.now();
            this.current = new Conversation(
                    convId, userId, null, "Test", null, "gpt-5.2",
                    ReasoningEffort.MEDIUM, JsonObject.EMPTY_OBJECT,
                    1, 0L, 2L, false, null, now, now);
        }

        @Override
        public Conversation create(NewConversation conversation) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<Conversation> findById(UUID userId, UUID conversationId) {
            return Optional.of(current);
        }

        @Override
        public List<Conversation> listRecent(UUID userId, UUID folderId, PageRequest page) {
            return List.of(current);
        }

        @Override
        public Message appendMessage(UUID userId, UUID conversationId, UUID runId, MessageRole role, String contentText, String partsJson) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<Message> listMessages(UUID userId, UUID conversationId, long afterSeq, int limit) {
            return List.of();
        }

        @Override
        public boolean advanceEpoch(UUID userId, UUID conversationId, int expectedEpoch, int newEpoch) {
            if (current.currentEpoch() != expectedEpoch) {
                return false;
            }
            current = new Conversation(
                    current.id(), current.userId(), current.folderId(), current.title(),
                    current.defaultAgentProfileId(), current.modelName(), current.reasoningEffort(),
                    current.modelConfig(), newEpoch, current.lastInjectedCoreRev(), current.lastSeq(),
                    current.pinned(), current.archivedAt(), current.createdAt(), Instant.now());
            return true;
        }

        @Override
        public void updateLastInjectedCoreRev(UUID userId, UUID conversationId, long coreRev) {
            current = new Conversation(
                    current.id(), current.userId(), current.folderId(), current.title(),
                    current.defaultAgentProfileId(), current.modelName(), current.reasoningEffort(),
                    current.modelConfig(), current.currentEpoch(), Math.max(current.lastInjectedCoreRev(), coreRev),
                    current.lastSeq(), current.pinned(), current.archivedAt(), current.createdAt(), Instant.now());
        }
    }
}
