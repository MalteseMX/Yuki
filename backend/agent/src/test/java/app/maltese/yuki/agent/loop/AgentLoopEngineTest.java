package app.maltese.yuki.agent.loop;

import app.maltese.yuki.agent.context.ContextAssembler;
import app.maltese.yuki.agent.context.ContextCompactor;
import app.maltese.yuki.agent.context.ContextItemCodec;
import app.maltese.yuki.agent.context.ReminderBuilder;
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
import app.maltese.yuki.domain.agent.WsEventPublisher;
import app.maltese.yuki.domain.agent.WsEventType;
import app.maltese.yuki.domain.assistant.Assistant;
import app.maltese.yuki.domain.assistant.AssistantMessage;
import app.maltese.yuki.domain.assistant.AssistantRepository;
import app.maltese.yuki.domain.assistant.AssistantUpdate;
import app.maltese.yuki.domain.assistant.NewAssistant;
import app.maltese.yuki.domain.assistant.NewAssistantMessage;
import app.maltese.yuki.domain.llm.LlmClient;
import app.maltese.yuki.domain.llm.LlmInputItem;
import app.maltese.yuki.domain.llm.LlmResponse;
import app.maltese.yuki.domain.shared.JsonObject;
import app.maltese.yuki.domain.shared.PlatformLimits;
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
    void twoStepToolLoopExecutesToolsConcurrentlyAndPublishesWsEvents() {
        TestHarness h = new TestHarness();
        AtomicInteger callCount = new AtomicInteger();

        LlmClient llm = (req, listener) -> {
            int n = callCount.incrementAndGet();
            if (n == 1) {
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
            assertThat(req.input()).anyMatch(i -> "reasoning".equals(i.type()) && "ENC_1".equals(i.encryptedContent()));
            assertThat(req.input()).anyMatch(i -> "function_call_output".equals(i.type()) && "call_a".equals(i.callId()));
            assertThat(req.input()).anyMatch(i -> "function_call_output".equals(i.type()) && "call_b".equals(i.callId()));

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
                WsEventType.ASSISTANT_STATUS,
                WsEventType.RUN_TOOL_STARTED,
                WsEventType.RUN_TOOL_FINISHED,
                WsEventType.MESSAGE_CREATED);
        assertThat(h.contextItems).extracting(ContextItem::itemType)
                .contains(ContextItemType.REASONING, ContextItemType.FUNCTION_CALL,
                        ContextItemType.FUNCTION_CALL_OUTPUT, ContextItemType.ASSISTANT_MESSAGE);
        // Verify Memory V2 search_text blacklist: reasoning & system_reminder are empty, tool outputs are preserved.
        assertThat(h.contextItems).filteredOn(ci -> ci.itemType() == ContextItemType.REASONING)
                .allSatisfy(ci -> assertThat(ci.searchText()).isEmpty());
        assertThat(h.contextItems).filteredOn(ci -> ci.itemType() == ContextItemType.SYSTEM_REMINDER)
                .allSatisfy(ci -> assertThat(ci.searchText()).isEmpty());
        assertThat(h.contextItems).filteredOn(ci -> ci.itemType() == ContextItemType.FUNCTION_CALL_OUTPUT)
                .isNotEmpty()
                .allSatisfy(ci -> assertThat(ci.searchText()).isNotBlank());
        assertThat(h.lastStepCount.get()).isEqualTo(2);
    }

    @Test
    void cancellationDuringStreamingForceStopAndInsufficientCreditsReturnTerminalOutcomes() {
        TestHarness h = new TestHarness();

        LlmClient streamingLlm = (req, listener) -> {
            h.cancellationPort.requestCancel(h.runId);
            listener.onHeartbeat();
            return new LlmResponse("resp", List.of(), TokenUsage.ZERO, 1, 1);
        };
        AgentStepResult cancelled = h.buildEngine(streamingLlm).executeStep(h.stepRequest(1, List.of()), () -> {
        });
        assertThat(cancelled.outcome()).isEqualTo(AgentStepOutcome.CANCELLED);
        h.cancellationPort.clear(h.runId);

        AgentStepResult forceStopped = h.buildEngine(streamingLlm).executeStep(
                h.stepRequest(PlatformLimits.DEFAULT_SOFT_STEP_WARN + PlatformLimits.DEFAULT_HARD_STEP_GRACE, List.of()),
                () -> {
                });
        assertThat(forceStopped.outcome()).isEqualTo(AgentStepOutcome.FORCE_STOPPED);

        LlmClient noCreditLlm = (req, listener) -> {
            throw new IllegalStateException("insufficient available credits");
        };
        AgentStepResult noCredit = h.buildEngine(noCreditLlm).executeStep(h.stepRequest(1, List.of()), () -> {
        });
        assertThat(noCredit.outcome()).isEqualTo(AgentStepOutcome.INSUFFICIENT_CREDITS);
    }

    private static final class TestHarness {
        final UUID userId = UUID.randomUUID();
        final UUID assistantId = UUID.randomUUID();
        final UUID runId = UUID.randomUUID();
        final ObjectMapper mapper = new ObjectMapper();
        final ContextItemCodec codec = new ContextItemCodec(mapper);
        final List<ContextItem> contextItems = Collections.synchronizedList(new ArrayList<>());
        final List<AssistantMessage> messages = Collections.synchronizedList(new ArrayList<>());
        final List<WsEventType> publishedEvents = Collections.synchronizedList(new ArrayList<>());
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

        final Assistant assistant;

        TestHarness() {
            Instant now = Instant.now();
            this.assistant = new Assistant(
                    assistantId, userId, "Yuki", null, "", "You are Yuki.", "gpt-5.2",
                    JsonObject.EMPTY_OBJECT, JsonObject.EMPTY_OBJECT,
                    1L, 1L, 0, 1, 0L, false, false, now, now, now);
            contextItems.add(new ContextItem(
                    itemSeq.getAndIncrement(), userId, assistantId, runId, 1, 0,
                    ContextItemType.USER_MESSAGE, null, null,
                    codec.encode(LlmInputItem.userText("Plan my week")), "Plan my week", 10, now));
        }

        AgentStepRequest stepRequest(int stepNo, List<String> steering) {
            return new AgentStepRequest(
                    userId, assistantId, runId, runId, null, 0, "main", "",
                    stepNo, PlatformLimits.DEFAULT_SOFT_STEP_WARN,
                    PlatformLimits.DEFAULT_MAX_INPUT_TOKENS, PlatformLimits.DEFAULT_COMPACT_RATIO,
                    4096, steering, "", "Plan my week", 0);
        }

        AgentLoopEngine buildEngine(LlmClient llm) {
            AssistantRepository assistantRepo = new AssistantRepository() {
                @Override
                public Assistant create(NewAssistant a) {
                    throw new UnsupportedOperationException();
                }

                @Override
                public Optional<Assistant> findById(UUID uid, UUID aid) {
                    return Optional.of(assistant);
                }

                @Override
                public List<Assistant> listByUser(UUID uid, Boolean archived) {
                    return List.of(assistant);
                }

                @Override
                public Optional<Assistant> update(UUID uid, UUID aid, AssistantUpdate patch) {
                    return Optional.of(assistant);
                }

                @Override
                public boolean softDelete(UUID uid, UUID aid) {
                    return false;
                }

                @Override
                public AssistantMessage appendMessage(NewAssistantMessage msg) {
                    Instant now = Instant.now();
                    AssistantMessage m = new AssistantMessage(
                            UUID.randomUUID(), msg.userId(), msg.assistantId(), msgSeq.incrementAndGet(),
                            msg.clientMsgId(), msg.role(), msg.senderType(), msg.runId(), msg.toolCallId(),
                            msg.contentText(), msg.partsJson(), msg.replyToSeq(), now, now);
                    messages.add(m);
                    return m;
                }

                @Override
                public Optional<AssistantMessage> attachMessageRunId(UUID messageId, UUID runId) {
                    return Optional.empty();
                }

                @Override
                public List<AssistantMessage> listMessagesAfterSeq(UUID uid, UUID aid, long afterSeq, int limit) {
                    return messages;
                }

                @Override
                public List<AssistantMessage> listMessagesBeforeSeq(UUID uid, UUID aid, long beforeSeq, int limit) {
                    return messages;
                }

                @Override
                public Optional<Assistant> markRead(UUID uid, UUID aid, long lastReadSeq) {
                    return Optional.of(assistant);
                }

                @Override
                public boolean advanceEpoch(UUID uid, UUID aid, int expectedEpoch, int newEpoch) {
                    return true;
                }

                @Override
                public long incrementCoreMemoryRev(UUID uid, UUID aid) {
                    return 1L;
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
                            userId, "u@yuki.dev", "user1", "h", "User", null,
                            AccountStatus.ACTIVE, null, "", false, "",
                            new JsonObject("{\"timezone\":\"Asia/Shanghai\"}"),
                            Instant.now(), Instant.now(), null));
                }

                @Override
                public Optional<UserAccount> findByEmail(String email) {
                    return Optional.empty();
                }

                @Override
                public Optional<UserAccount> findByUsername(String username) {
                    return Optional.empty();
                }

                @Override
                public Optional<UserAccount> findByIdentifier(String identifier) {
                    return Optional.empty();
                }

                @Override
                public Optional<UserAccount> updateProfile(UUID uid, String displayName, UUID avatarAssetId, JsonObject settingsJson) {
                    return Optional.empty();
                }

                @Override
                public boolean updatePasswordHash(UUID uid, String passwordHash) {
                    return false;
                }

                @Override
                public boolean markEmailVerified(UUID uid, Instant verifiedAt) {
                    return false;
                }

                @Override
                public boolean updateTotp(UUID uid, String totpSecretEnc, boolean enabled) {
                    return false;
                }

                @Override
                public boolean softDelete(UUID uid, Instant deletedAt) {
                    return false;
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
                public Optional<AgentRun> findActiveRootRun(UUID uid, UUID aid) {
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
                public Optional<ContextCheckpoint> findCheckpoint(UUID aid, int epoch) {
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
                                itemSeq.getAndIncrement(), n.userId(), n.assistantId(), n.runId(),
                                n.epoch(), n.stepNo(), n.itemType(), n.refMessageId(), n.coreRevInjected(),
                                n.payloadJson(), n.searchText(), n.tokenCount(), Instant.now());
                        contextItems.add(ci);
                        added.add(ci);
                    }
                    return added;
                }

                @Override
                public List<ContextItem> listEpochItems(UUID aid, int epoch) {
                    return new ArrayList<>(contextItems);
                }

                @Override
                public int sumEpochTokens(UUID aid, int epoch) {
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

            WsEventPublisher publisher = (uid, aid, type, dataJson) -> publishedEvents.add(type);

            ContextAssembler assembler = new ContextAssembler(ctxRepo, codec, null);
            ReminderBuilder reminder = new ReminderBuilder(null);
            ContextCompactor compactor = new ContextCompactor(llm, ctxRepo, assistantRepo, null, codec);
            return new AgentLoopEngine(
                    assistantRepo, userRepo, runRepo, ctxRepo,
                    assembler, reminder, compactor, llm, tools,
                    publisher, cancellationPort, codec, mapper,
                    Clock.fixed(Instant.parse("2026-12-14T08:00:00Z"), ZoneOffset.UTC));
        }
    }
}
