package app.maltese.yuki.agent.loop;

import app.maltese.yuki.agent.context.ContextAssembler;
import app.maltese.yuki.agent.context.ContextCompactor;
import app.maltese.yuki.agent.context.ContextItemCodec;
import app.maltese.yuki.agent.context.ReminderBuilder;
import app.maltese.yuki.common.pagination.PageRequest;
import app.maltese.yuki.domain.account.AccountStatus;
import app.maltese.yuki.domain.account.NewUserAccount;
import app.maltese.yuki.domain.account.UserAccount;
import app.maltese.yuki.domain.account.UserAccountRepository;
import app.maltese.yuki.domain.agent.AgentRun;
import app.maltese.yuki.domain.agent.AgentRunRepository;
import app.maltese.yuki.domain.agent.AgentRunStatus;
import app.maltese.yuki.domain.agent.ContextCheckpoint;
import app.maltese.yuki.domain.agent.ContextItem;
import app.maltese.yuki.domain.agent.ContextItemType;
import app.maltese.yuki.domain.agent.ContextRepository;
import app.maltese.yuki.domain.agent.NewAgentRun;
import app.maltese.yuki.domain.agent.NewContextCheckpoint;
import app.maltese.yuki.domain.agent.NewContextItem;
import app.maltese.yuki.domain.agent.RunCancellationPort;
import app.maltese.yuki.domain.agent.RunEventPublisher;
import app.maltese.yuki.domain.agent.RunEventType;
import app.maltese.yuki.domain.conversation.Conversation;
import app.maltese.yuki.domain.conversation.ConversationRepository;
import app.maltese.yuki.domain.conversation.Message;
import app.maltese.yuki.domain.conversation.MessageRole;
import app.maltese.yuki.domain.conversation.NewConversation;
import app.maltese.yuki.domain.llm.LlmClient;
import app.maltese.yuki.domain.llm.LlmInputItem;
import app.maltese.yuki.domain.llm.LlmResponse;
import app.maltese.yuki.domain.shared.JsonObject;
import app.maltese.yuki.domain.shared.PlatformLimits;
import app.maltese.yuki.domain.shared.ReasoningEffort;
import app.maltese.yuki.domain.shared.TokenUsage;
import app.maltese.yuki.domain.tool.ProgramAccess;
import app.maltese.yuki.domain.tool.ToolDispatcher;
import app.maltese.yuki.domain.tool.ToolExecContext;
import app.maltese.yuki.domain.tool.ToolResult;
import app.maltese.yuki.domain.tool.ToolRisk;
import app.maltese.yuki.domain.tool.ToolSpec;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

class AgentLoopEngineTest {

    @Test
    void twoStepToolLoopStreamsDeltasExecutesToolsConcurrentlyAndPersistsContext() {
        TestHarness h = new TestHarness();
        AtomicInteger callCount = new AtomicInteger();

        LlmClient llm = (req, listener) -> {
            int n = callCount.incrementAndGet();
            if (n == 1) {
                listener.onReasoningDelta("Need to read two files");
                listener.onHeartbeat();
                return new LlmResponse(
                        "resp_1",
                        List.of(
                                LlmInputItem.reasoning("rs_1", "ENC_1", List.of("Need to read two files")),
                                LlmInputItem.functionCall("fc_1", "call_a", "workspace_read", "{\"path\":\"a.md\"}"),
                                LlmInputItem.functionCall("fc_2", "call_b", "workspace_read", "{\"path\":\"b.md\"}")),
                        new TokenUsage(500, 0, 120, 40),
                        15,
                        30);
            }
            // Step 2 must see both function_call_outputs and verbatim ENC_1 reasoning.
            assertThat(req.input()).anyMatch(i -> "reasoning".equals(i.type()) && "ENC_1".equals(i.encryptedContent()));
            assertThat(req.input()).anyMatch(i -> "function_call_output".equals(i.type()) && "call_a".equals(i.callId()));
            assertThat(req.input()).anyMatch(i -> "function_call_output".equals(i.type()) && "call_b".equals(i.callId()));

            listener.onTextDelta("Here is ");
            listener.onTextDelta("your plan.");
            return new LlmResponse(
                    "resp_2",
                    List.of(LlmInputItem.assistantText("msg_2", "Here is your plan.")),
                    new TokenUsage(700, 400, 80, 0),
                    10,
                    25);
        };

        AgentLoopEngine engine = h.buildEngine(llm);
        AgentStepResult step1 = engine.executeStep(h.stepRequest(1, List.of()), () -> {
        });
        assertThat(step1.outcome()).isEqualTo(AgentStepOutcome.CONTINUE_TOOL_LOOP);
        assertThat(step1.toolCallsExecuted()).isEqualTo(2);

        AgentStepResult step2 = engine.executeStep(h.stepRequest(2, List.of("Keep it concise")), () -> {
        });
        assertThat(step2.outcome()).isEqualTo(AgentStepOutcome.COMPLETED);
        assertThat(step2.assistantText()).isEqualTo("Here is your plan.");
        assertThat(step2.persistedMessageId()).isNotNull();

        assertThat(h.publishedEvents).contains(
                RunEventType.RUN_STEP_STARTED,
                RunEventType.RUN_REASONING_DELTA,
                RunEventType.RUN_TOOL_STARTED,
                RunEventType.RUN_TOOL_FINISHED,
                RunEventType.RUN_MESSAGE_DELTA,
                RunEventType.RUN_MESSAGE_COMPLETED);
        assertThat(h.contextItems).extracting(ContextItem::itemType)
                .contains(ContextItemType.REASONING, ContextItemType.FUNCTION_CALL,
                        ContextItemType.FUNCTION_CALL_OUTPUT, ContextItemType.ASSISTANT_MESSAGE);
        assertThat(h.lastStepCount.get()).isEqualTo(2);
    }

    @Test
    void cancellationDuringStreamingForceStopAndInsufficientCreditsReturnTerminalOutcomes() {
        TestHarness h = new TestHarness();

        // 1. Cancelled during streaming heartbeat
        LlmClient streamingLlm = (req, listener) -> {
            h.cancellationPort.requestCancel(h.runId);
            listener.onHeartbeat();
            return new LlmResponse("resp", List.of(), TokenUsage.ZERO, 1, 1);
        };
        AgentStepResult cancelled = h.buildEngine(streamingLlm).executeStep(h.stepRequest(1, List.of()), () -> {
        });
        assertThat(cancelled.outcome()).isEqualTo(AgentStepOutcome.CANCELLED);
        h.cancellationPort.clear(h.runId);

        // 2. Hard step limit (550) -> FORCE_STOPPED
        AgentStepResult forceStopped = h.buildEngine(streamingLlm).executeStep(
                h.stepRequest(PlatformLimits.DEFAULT_SOFT_STEP_WARN + PlatformLimits.DEFAULT_HARD_STEP_GRACE, List.of()),
                () -> {
                });
        assertThat(forceStopped.outcome()).isEqualTo(AgentStepOutcome.FORCE_STOPPED);

        // 3. Insufficient credits -> INSUFFICIENT_CREDITS
        LlmClient noCreditLlm = (req, listener) -> {
            throw new IllegalStateException("insufficient available credits");
        };
        AgentStepResult noCredit = h.buildEngine(noCreditLlm).executeStep(h.stepRequest(1, List.of()), () -> {
        });
        assertThat(noCredit.outcome()).isEqualTo(AgentStepOutcome.INSUFFICIENT_CREDITS);
    }

    private static final class TestHarness {
        final UUID userId = UUID.randomUUID();
        final UUID convId = UUID.randomUUID();
        final UUID runId = UUID.randomUUID();
        final ObjectMapper mapper = new ObjectMapper();
        final ContextItemCodec codec = new ContextItemCodec(mapper);
        final List<ContextItem> contextItems = Collections.synchronizedList(new ArrayList<>());
        final List<Message> messages = Collections.synchronizedList(new ArrayList<>());
        final List<RunEventType> publishedEvents = Collections.synchronizedList(new ArrayList<>());
        final AtomicLong msgSeq = new AtomicLong(1);
        final AtomicInteger itemSeq = new AtomicInteger(1);
        final AtomicInteger lastStepCount = new AtomicInteger(0);
        final Set<UUID> cancelledRuns = ConcurrentHashMap.newKeySet();

        final RunCancellationPort cancellationPort = new RunCancellationPort() {
            @Override
            public void requestCancel(UUID id) {
                cancelledRuns.add(id);
            }

            @Override
            public boolean isCancelled(UUID id) {
                return cancelledRuns.contains(id);
            }

            @Override
            public void clear(UUID id) {
                cancelledRuns.remove(id);
            }
        };

        final Conversation conversation;

        TestHarness() {
            Instant now = Instant.now();
            this.conversation = new Conversation(
                    convId, userId, null, "Test Conv", null, "gpt-5.2",
                    ReasoningEffort.MEDIUM, JsonObject.EMPTY_OBJECT,
                    1, 0L, 1L, false, null, now, now);
            contextItems.add(new ContextItem(
                    itemSeq.getAndIncrement(), userId, convId, runId, 1, 0,
                    ContextItemType.USER_MESSAGE, null, null,
                    codec.encode(LlmInputItem.userText("Plan my week")), "Plan my week", 10, now));
        }

        AgentStepRequest stepRequest(int stepNo, List<String> steering) {
            return new AgentStepRequest(
                    userId, convId, runId, runId, null, "main", "",
                    stepNo, PlatformLimits.DEFAULT_SOFT_STEP_WARN,
                    PlatformLimits.DEFAULT_MAX_INPUT_TOKENS, PlatformLimits.DEFAULT_COMPACT_RATIO,
                    4096, steering, "", "Plan my week", 0);
        }

        AgentLoopEngine buildEngine(LlmClient llm) {
            ConversationRepository convRepo = new ConversationRepository() {
                @Override
                public Conversation create(NewConversation c) {
                    throw new UnsupportedOperationException();
                }

                @Override
                public Optional<Conversation> findById(UUID uid, UUID cid) {
                    return Optional.of(conversation);
                }

                @Override
                public List<Conversation> listRecent(UUID uid, UUID fid, PageRequest page) {
                    return List.of(conversation);
                }

                @Override
                public Message appendMessage(UUID uid, UUID cid, UUID rid, MessageRole role, String text, String parts) {
                    Message m = new Message(UUID.randomUUID(), uid, cid, rid, msgSeq.incrementAndGet(),
                            role, text, new JsonObject(parts), Instant.now());
                    messages.add(m);
                    return m;
                }

                @Override
                public List<Message> listMessages(UUID uid, UUID cid, long afterSeq, int limit) {
                    return messages;
                }

                @Override
                public void updateLastInjectedCoreRev(UUID uid, UUID cid, long rev) {
                }
            };

            UserAccountRepository userRepo = new UserAccountRepository() {
                @Override
                public UserAccount create(NewUserAccount u) {
                    throw new UnsupportedOperationException();
                }

                @Override
                public Optional<UserAccount> findById(UUID id) {
                    return Optional.of(new UserAccount(
                            userId, "u@yuki.dev", "h", "User", "Asia/Shanghai",
                            AccountStatus.ACTIVE, JsonObject.EMPTY_OBJECT, Instant.now(), Instant.now()));
                }

                @Override
                public Optional<UserAccount> findByEmail(String email) {
                    return Optional.empty();
                }
            };

            AgentRunRepository runRepo = new AgentRunRepository() {
                @Override
                public AgentRun create(NewAgentRun run) {
                    throw new UnsupportedOperationException();
                }

                @Override
                public Optional<AgentRun> findById(UUID uid, UUID rid) {
                    return Optional.empty();
                }

                @Override
                public Optional<AgentRun> findActiveRootRun(UUID uid, UUID cid) {
                    return Optional.empty();
                }

                @Override
                public List<AgentRun> listByRootRunId(UUID uid, UUID rrid) {
                    return List.of();
                }

                @Override
                public void recordStepProgress(UUID rid, int stepCount, TokenUsage deltaUsage) {
                    lastStepCount.set(stepCount);
                }

                @Override
                public Optional<AgentRun> finish(UUID rid, AgentRunStatus status, String errorJson) {
                    return Optional.empty();
                }
            };

            ContextRepository ctxRepo = new ContextRepository() {
                @Override
                public Optional<ContextCheckpoint> findCheckpoint(UUID cid, int epoch) {
                    return Optional.empty();
                }

                @Override
                public ContextCheckpoint saveCheckpoint(NewContextCheckpoint checkpoint) {
                    throw new UnsupportedOperationException();
                }

                @Override
                public List<ContextItem> appendItems(List<NewContextItem> items) {
                    List<ContextItem> added = new ArrayList<>();
                    for (NewContextItem n : items) {
                        ContextItem ci = new ContextItem(
                                itemSeq.getAndIncrement(), n.userId(), n.conversationId(), n.runId(),
                                n.epoch(), n.stepNo(), n.itemType(), n.refMessageId(), n.coreRevInjected(),
                                n.payloadJson(), n.searchText(), n.tokenCount(), Instant.now());
                        contextItems.add(ci);
                        added.add(ci);
                    }
                    return added;
                }

                @Override
                public List<ContextItem> listEpochItems(UUID cid, int epoch) {
                    return new ArrayList<>(contextItems);
                }

                @Override
                public int sumEpochTokens(UUID cid, int epoch) {
                    return contextItems.stream().mapToInt(ContextItem::tokenCount).sum();
                }
            };

            ToolDispatcher tools = new ToolDispatcher() {
                @Override
                public List<ToolSpec> listAvailableTools(UUID uid, String role) {
                    return List.of(new ToolSpec(
                            "workspace_read", "Read a file", JsonObject.EMPTY_OBJECT,
                            ToolRisk.SAFE, ProgramAccess.READ));
                }

                @Override
                public ToolResult execute(ToolExecContext ctx, String toolName, String argsJson, int idx) {
                    return ToolResult.ok("content-for-" + argsJson);
                }
            };

            RunEventPublisher publisher = new RunEventPublisher() {
                @Override
                public String publishRunEvent(UUID rid, RunEventType type, String dataJson) {
                    publishedEvents.add(type);
                    return "1-0";
                }

                @Override
                public String publishUserEvent(UUID uid, RunEventType type, String dataJson) {
                    publishedEvents.add(type);
                    return "1-0";
                }
            };

            ContextAssembler assembler = new ContextAssembler(ctxRepo, codec, null);
            ReminderBuilder reminder = new ReminderBuilder(null);
            ContextCompactor compactor = new ContextCompactor(llm, ctxRepo, convRepo, null, codec);
            return new AgentLoopEngine(
                    convRepo, userRepo, runRepo, ctxRepo,
                    assembler, reminder, compactor, llm, tools,
                    publisher, cancellationPort, codec, mapper,
                    Clock.fixed(Instant.parse("2026-12-14T08:00:00Z"), ZoneOffset.UTC));
        }
    }
}
