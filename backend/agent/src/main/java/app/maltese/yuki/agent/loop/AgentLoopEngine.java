package app.maltese.yuki.agent.loop;

import app.maltese.yuki.agent.context.AssembledContext;
import app.maltese.yuki.agent.context.CompactionResult;
import app.maltese.yuki.agent.context.ContextAssembler;
import app.maltese.yuki.agent.context.ContextCompactor;
import app.maltese.yuki.agent.context.ContextItemCodec;
import app.maltese.yuki.agent.context.ReminderBuilder;
import app.maltese.yuki.agent.context.ReminderInput;
import app.maltese.yuki.agent.context.ReminderOutput;
import app.maltese.yuki.common.crypto.TokenEstimator;
import app.maltese.yuki.domain.account.UserAccount;
import app.maltese.yuki.domain.account.UserAccountRepository;
import app.maltese.yuki.domain.agent.AgentRunRepository;
import app.maltese.yuki.domain.agent.ContextItemType;
import app.maltese.yuki.domain.agent.ContextRepository;
import app.maltese.yuki.domain.agent.NewContextItem;
import app.maltese.yuki.domain.agent.RunCancellationPort;
import app.maltese.yuki.domain.agent.RunEventPublisher;
import app.maltese.yuki.domain.agent.RunEventType;
import app.maltese.yuki.domain.conversation.Conversation;
import app.maltese.yuki.domain.conversation.ConversationRepository;
import app.maltese.yuki.domain.conversation.Message;
import app.maltese.yuki.domain.conversation.MessageRole;
import app.maltese.yuki.domain.llm.LlmClient;
import app.maltese.yuki.domain.llm.LlmContentPart;
import app.maltese.yuki.domain.llm.LlmInputItem;
import app.maltese.yuki.domain.llm.LlmRequest;
import app.maltese.yuki.domain.llm.LlmResponse;
import app.maltese.yuki.domain.llm.LlmStreamListener;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.PlatformLimits;
import app.maltese.yuki.domain.tool.ToolDispatcher;
import app.maltese.yuki.domain.tool.ToolExecContext;
import app.maltese.yuki.domain.tool.ToolResult;
import app.maltese.yuki.domain.tool.ToolSpec;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Core 6-step cognitive loop engine executing one durable iteration at a time:
 * <ol>
 *   <li>Assemble L0 context window (preserving encrypted reasoning & Base64 hydrating images).</li>
 *   <li>Build Step 2 reminder (local time, global L1 delta, schedule notice, steering, 500-step warning).</li>
 *   <li>Run synchronous 80% compaction if needed and reload new epoch context.</li>
 *   <li>Stream stateless LLM response while forwarding SSE deltas and activity heartbeats.</li>
 *   <li>Dispatch tool calls concurrently on Java 21 virtual threads via {@link ToolDispatcher}.</li>
 *   <li>Persist context items, structured assistant message, and run progress atomically.</li>
 * </ol>
 */
public final class AgentLoopEngine {

    private static final String DEFAULT_INSTRUCTIONS = """
            You are Yuki, a helpful, precise personal AI workspace assistant.
            Use available tools when needed, keep responses well-structured in Markdown,
            and respect all user preferences and workspace constraints.
            """;

    private final ConversationRepository conversationRepository;
    private final UserAccountRepository userAccountRepository;
    private final AgentRunRepository agentRunRepository;
    private final ContextRepository contextRepository;
    private final ContextAssembler contextAssembler;
    private final ReminderBuilder reminderBuilder;
    private final ContextCompactor contextCompactor;
    private final LlmClient llmClient;
    private final ToolDispatcher toolDispatcher;
    private final RunEventPublisher eventPublisher;
    private final RunCancellationPort cancellationPort;
    private final ContextItemCodec codec;
    private final ObjectMapper mapper;
    private final Clock clock;

    public AgentLoopEngine(
            ConversationRepository conversationRepository,
            UserAccountRepository userAccountRepository,
            AgentRunRepository agentRunRepository,
            ContextRepository contextRepository,
            ContextAssembler contextAssembler,
            ReminderBuilder reminderBuilder,
            ContextCompactor contextCompactor,
            LlmClient llmClient,
            ToolDispatcher toolDispatcher,
            RunEventPublisher eventPublisher,
            RunCancellationPort cancellationPort,
            ContextItemCodec codec,
            ObjectMapper mapper,
            Clock clock) {
        this.conversationRepository = DomainPreconditions.requireNonNull(conversationRepository, "conversationRepository");
        this.userAccountRepository = DomainPreconditions.requireNonNull(userAccountRepository, "userAccountRepository");
        this.agentRunRepository = DomainPreconditions.requireNonNull(agentRunRepository, "agentRunRepository");
        this.contextRepository = DomainPreconditions.requireNonNull(contextRepository, "contextRepository");
        this.contextAssembler = DomainPreconditions.requireNonNull(contextAssembler, "contextAssembler");
        this.reminderBuilder = DomainPreconditions.requireNonNull(reminderBuilder, "reminderBuilder");
        this.contextCompactor = DomainPreconditions.requireNonNull(contextCompactor, "contextCompactor");
        this.llmClient = DomainPreconditions.requireNonNull(llmClient, "llmClient");
        this.toolDispatcher = DomainPreconditions.requireNonNull(toolDispatcher, "toolDispatcher");
        this.eventPublisher = eventPublisher == null ? RunEventPublisher.noop() : eventPublisher;
        this.cancellationPort = cancellationPort == null ? RunCancellationPort.noop() : cancellationPort;
        this.codec = codec == null ? new ContextItemCodec(mapper) : codec;
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    public AgentStepResult executeStep(AgentStepRequest req, Runnable heartbeat) {
        DomainPreconditions.requireNonNull(req, "req");
        Runnable safeHeartbeat = heartbeat == null ? () -> {
        } : heartbeat;

        Conversation conversation = conversationRepository.findById(req.userId(), req.conversationId())
                .orElseThrow(() -> new IllegalStateException("conversation not found: " + req.conversationId()));
        int epoch = conversation.currentEpoch();

        int hardLimit = req.softWarnStep() + PlatformLimits.DEFAULT_HARD_STEP_GRACE;
        if (req.stepNo() >= hardLimit) {
            return AgentStepResult.terminal(
                    AgentStepOutcome.FORCE_STOPPED,
                    req.stepNo(),
                    epoch,
                    "STEP_LIMIT_REACHED",
                    "Reached hard step limit " + hardLimit);
        }
        if (cancellationPort.isCancelled(req.runId()) || cancellationPort.isCancelled(req.rootRunId())) {
            return AgentStepResult.terminal(
                    AgentStepOutcome.CANCELLED, req.stepNo(), epoch, "RUN_CANCELLED", "Cancelled before step");
        }

        publishStepStarted(req);

        // Step 1: Assemble active L0 context window.
        AssembledContext assembled = contextAssembler.assemble(req.userId(), req.conversationId(), epoch);

        // Step 2: Build dynamic system reminder (time, L1 delta, schedule, steering, 500-step warning).
        String timezone = userAccountRepository.findById(req.userId())
                .map(UserAccount::timezone)
                .orElse("Asia/Shanghai");
        ReminderOutput reminder = reminderBuilder.build(new ReminderInput(
                req.userId(),
                timezone,
                clock.instant(),
                req.stepNo(),
                req.softWarnStep(),
                conversation.lastInjectedCoreRev(),
                req.steeringMessages(),
                req.scheduleNotice()));

        if (reminder.injectedCoreRev() != null) {
            conversationRepository.updateLastInjectedCoreRev(
                    req.userId(), req.conversationId(), reminder.injectedCoreRev());
        }

        // Step 3: Synchronous 80% self-compaction if over threshold.
        int projectedTokens = assembled.estimatedTokens() + reminder.estimatedTokens();
        AssembledContext projected = new AssembledContext(
                assembled.epoch(),
                assembled.checkpoint(),
                assembled.persistedItems(),
                assembled.llmInputItems(),
                projectedTokens);
        Optional<CompactionResult> compacted = contextCompactor.compactIfNeeded(
                conversation,
                projected,
                req.runId(),
                req.stepNo(),
                req.maxInputTokens(),
                req.compactRatio(),
                false);
        if (compacted.isPresent()) {
            CompactionResult cr = compacted.get();
            epoch = cr.newEpoch();
            publishCompacted(req, cr);
            assembled = contextAssembler.assemble(req.userId(), req.conversationId(), epoch);
        }

        // Step 4: Call stateless LLM via streaming Responses API.
        List<LlmInputItem> inputItems = new ArrayList<>(assembled.llmInputItems().size() + 1);
        inputItems.addAll(assembled.llmInputItems());
        inputItems.add(reminder.inputItem());

        List<ToolSpec> tools = toolDispatcher.listAvailableTools(req.userId(), req.agentRole());
        String instructions = req.instructions().isBlank() ? DEFAULT_INSTRUCTIONS : req.instructions();

        LlmRequest llmRequest = new LlmRequest(
                conversation.modelName(),
                instructions,
                inputItems,
                tools,
                req.maxOutputTokens(),
                conversation.reasoningEffort(),
                "yuki:" + req.conversationId() + ":e" + epoch,
                true,
                req.userId(),
                req.conversationId(),
                req.runId(),
                req.stepNo(),
                "chat",
                true,
                req.runId() + ":step:" + req.stepNo());

        LlmResponse response;
        try {
            response = llmClient.streamResponse(llmRequest, new LlmStreamListener() {
                @Override
                public void onReasoningDelta(String delta) {
                    if (delta != null && !delta.isEmpty()) {
                        publishDelta(req, RunEventType.RUN_REASONING_DELTA, delta);
                    }
                }

                @Override
                public void onTextDelta(String delta) {
                    if (delta != null && !delta.isEmpty()) {
                        publishDelta(req, RunEventType.RUN_MESSAGE_DELTA, delta);
                    }
                }

                @Override
                public void onHeartbeat() {
                    safeHeartbeat.run();
                    if (cancellationPort.isCancelled(req.runId())
                            || cancellationPort.isCancelled(req.rootRunId())) {
                        throw new RunCancelledException("Run cancelled during LLM streaming");
                    }
                }
            });
        } catch (RunCancelledException cancelled) {
            return AgentStepResult.terminal(
                    AgentStepOutcome.CANCELLED, req.stepNo(), epoch, "RUN_CANCELLED", cancelled.getMessage());
        } catch (IllegalStateException ex) {
            if (isInsufficientCredits(ex)) {
                return AgentStepResult.terminal(
                        AgentStepOutcome.INSUFFICIENT_CREDITS,
                        req.stepNo(),
                        epoch,
                        "INSUFFICIENT_CREDITS",
                        ex.getMessage());
            }
            throw ex;
        }

        if (cancellationPort.isCancelled(req.runId()) || cancellationPort.isCancelled(req.rootRunId())) {
            return AgentStepResult.terminal(
                    AgentStepOutcome.CANCELLED, req.stepNo(), epoch, "RUN_CANCELLED", "Cancelled after LLM step");
        }

        // Partition model outputs into reasoning, assistant text, and function_call invocations.
        List<LlmInputItem> functionCalls = new ArrayList<>();
        StringBuilder assistantText = new StringBuilder();
        List<Map<String, Object>> messageParts = new ArrayList<>();

        for (LlmInputItem outItem : response.outputItems()) {
            switch (outItem.type()) {
                case "reasoning" -> {
                    if (!outItem.reasoningSummary().isEmpty()) {
                        Map<String, Object> part = new LinkedHashMap<>();
                        part.put("type", "reasoning");
                        part.put("summary", String.join("\n", outItem.reasoningSummary()));
                        messageParts.add(part);
                    }
                }
                case "message" -> {
                    for (LlmContentPart cp : outItem.content()) {
                        if (cp.text() != null && !cp.text().isEmpty()) {
                            if (!assistantText.isEmpty()) {
                                assistantText.append('\n');
                            }
                            assistantText.append(cp.text());
                            Map<String, Object> part = new LinkedHashMap<>();
                            part.put("type", "text");
                            part.put("text", cp.text());
                            messageParts.add(part);
                        }
                    }
                }
                case "function_call" -> functionCalls.add(outItem);
                default -> {
                }
            }
        }

        // Step 5: Execute tool calls concurrently on Java 21 virtual threads, preserving declaration order.
        List<ExecutedToolCall> executedTools = List.of();
        if (!functionCalls.isEmpty()) {
            try {
                executedTools = executeToolsConcurrently(req, epoch, functionCalls, safeHeartbeat);
            } catch (RunCancelledException cancelled) {
                return AgentStepResult.terminal(
                        AgentStepOutcome.CANCELLED, req.stepNo(), epoch, "RUN_CANCELLED", cancelled.getMessage());
            }
            for (ExecutedToolCall etc : executedTools) {
                Map<String, Object> part = new LinkedHashMap<>();
                part.put("type", "tool_call");
                part.put("tool_call_id", etc.toolCallId().toString());
                part.put("tool_name", etc.call().name());
                part.put("status", etc.result().error() ? "failed" : "succeeded");
                part.put("duration_ms", etc.durationMs());
                part.put("result_preview", preview(etc.result().output(), 240));
                messageParts.add(part);
            }
        }

        // Step 6: Persist context items, structured assistant message (if applicable), and run progress.
        List<NewContextItem> toPersist = new ArrayList<>();
        if (shouldPersistReminder(req, reminder)) {
            String reminderPayload = codec.encode(reminder.inputItem());
            toPersist.add(new NewContextItem(
                    req.userId(),
                    req.conversationId(),
                    req.runId(),
                    epoch,
                    req.stepNo(),
                    ContextItemType.SYSTEM_REMINDER,
                    null,
                    reminder.injectedCoreRev(),
                    reminderPayload,
                    reminder.renderedText(),
                    reminder.estimatedTokens()));
        }

        UUID persistedMessageId = null;
        Long persistedMessageSeq = null;
        if (!assistantText.isEmpty() || !messageParts.isEmpty()) {
            String partsJson = mapper.writeValueAsString(messageParts);
            Message savedMsg = conversationRepository.appendMessage(
                    req.userId(),
                    req.conversationId(),
                    req.runId(),
                    MessageRole.ASSISTANT,
                    assistantText.toString(),
                    partsJson);
            persistedMessageId = savedMsg.id();
            persistedMessageSeq = savedMsg.seq();
            publishMessageCompleted(req, savedMsg, messageParts);
        }

        for (LlmInputItem outItem : response.outputItems()) {
            ContextItemType type = switch (outItem.type()) {
                case "reasoning" -> ContextItemType.REASONING;
                case "message" -> ContextItemType.ASSISTANT_MESSAGE;
                case "function_call" -> ContextItemType.FUNCTION_CALL;
                default -> null;
            };
            if (type == null) {
                continue;
            }
            String payload = codec.encode(outItem);
            String searchText = ContextItemCodec.extractSearchText(outItem);
            toPersist.add(new NewContextItem(
                    req.userId(),
                    req.conversationId(),
                    req.runId(),
                    epoch,
                    req.stepNo(),
                    type,
                    type == ContextItemType.ASSISTANT_MESSAGE ? persistedMessageId : null,
                    null,
                    payload,
                    searchText,
                    TokenEstimator.estimateText(payload)));
        }

        for (ExecutedToolCall etc : executedTools) {
            LlmInputItem outputItem = LlmInputItem.functionCallOutput(etc.call().callId(), etc.result().output());
            String payload = codec.encode(outputItem);
            toPersist.add(new NewContextItem(
                    req.userId(),
                    req.conversationId(),
                    req.runId(),
                    epoch,
                    req.stepNo(),
                    ContextItemType.FUNCTION_CALL_OUTPUT,
                    null,
                    null,
                    payload,
                    etc.result().output(),
                    TokenEstimator.estimateText(payload)));
        }

        contextRepository.appendItems(toPersist);
        agentRunRepository.recordStepProgress(req.runId(), req.stepNo(), response.usage());

        AgentStepOutcome outcome = functionCalls.isEmpty()
                ? AgentStepOutcome.COMPLETED
                : AgentStepOutcome.CONTINUE_TOOL_LOOP;
        return new AgentStepResult(
                outcome,
                req.stepNo(),
                epoch,
                executedTools.size(),
                persistedMessageId,
                persistedMessageSeq,
                response.usage(),
                assistantText.toString(),
                null,
                null);
    }

    private List<ExecutedToolCall> executeToolsConcurrently(
            AgentStepRequest req,
            int epoch,
            List<LlmInputItem> functionCalls,
            Runnable heartbeat) {
        List<ExecutedToolCall> results = new ArrayList<>(functionCalls.size());
        try (ExecutorService vthreads = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<ExecutedToolCall>> futures = new ArrayList<>(functionCalls.size());
            for (int i = 0; i < functionCalls.size(); i++) {
                final LlmInputItem call = functionCalls.get(i);
                final int callIndex = req.startingToolCallIndex() + i;
                final UUID toolCallId = UUID.randomUUID();
                Callable<ExecutedToolCall> task = () -> {
                    if (cancellationPort.isCancelled(req.runId())
                            || cancellationPort.isCancelled(req.rootRunId())) {
                        throw new RunCancelledException("Run cancelled before tool execution");
                    }
                    publishToolStarted(req, toolCallId, call);
                    long startMs = System.currentTimeMillis();
                    ToolExecContext execCtx = new ToolExecContext(
                            req.userId(),
                            req.conversationId(),
                            req.rootRunId(),
                            req.runId(),
                            epoch,
                            req.stepNo(),
                            toolCallId,
                            req.agentRole(),
                            req.recentGoal());
                    ToolResult result;
                    try {
                        result = toolDispatcher.execute(execCtx, call.name(), call.arguments(), callIndex);
                    } catch (RuntimeException ex) {
                        result = ToolResult.failed("Tool execution error: " + ex.getMessage());
                    }
                    long durationMs = Math.max(0L, System.currentTimeMillis() - startMs);
                    publishToolFinished(req, toolCallId, call, result, durationMs);
                    return new ExecutedToolCall(toolCallId, call, result, durationMs);
                };
                futures.add(vthreads.submit(task));
            }

            for (Future<ExecutedToolCall> future : futures) {
                heartbeat.run();
                try {
                    results.add(future.get());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new RunCancelledException("Interrupted waiting for tool completion");
                } catch (ExecutionException e) {
                    Throwable cause = e.getCause();
                    if (cause instanceof RunCancelledException rce) {
                        throw rce;
                    }
                    if (cause instanceof RuntimeException re) {
                        throw re;
                    }
                    throw new IllegalStateException("Tool execution failed", cause);
                }
            }
        }
        return results;
    }

    private static boolean shouldPersistReminder(AgentStepRequest req, ReminderOutput reminder) {
        return reminder.injectedCoreRev() != null
                || !req.steeringMessages().isEmpty()
                || !req.scheduleNotice().isBlank()
                || reminder.softStepWarningTriggered();
    }

    private static boolean isInsufficientCredits(IllegalStateException ex) {
        String msg = ex.getMessage();
        return msg != null && msg.toLowerCase(Locale.ROOT).contains("insufficient");
    }

    private void publishStepStarted(AgentStepRequest req) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("root_run_id", req.rootRunId().toString());
        data.put("run_id", req.runId().toString());
        data.put("parent_run_id", req.parentRunId() == null ? null : req.parentRunId().toString());
        data.put("agent_role", req.agentRole());
        data.put("step_no", req.stepNo());
        eventPublisher.publishRunEvent(req.rootRunId(), RunEventType.RUN_STEP_STARTED, toJson(data));
    }

    private void publishCompacted(AgentStepRequest req, CompactionResult cr) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("run_id", req.runId().toString());
        data.put("old_epoch", cr.oldEpoch());
        data.put("new_epoch", cr.newEpoch());
        data.put("summarized_items", cr.summarizedItems());
        data.put("retained_items", cr.retainedItems());
        eventPublisher.publishRunEvent(req.rootRunId(), RunEventType.RUN_COMPACTED, toJson(data));
    }

    private void publishDelta(AgentStepRequest req, RunEventType type, String delta) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("root_run_id", req.rootRunId().toString());
        data.put("run_id", req.runId().toString());
        data.put("agent_role", req.agentRole());
        data.put("delta", delta);
        eventPublisher.publishRunEvent(req.rootRunId(), type, toJson(data));
    }

    private void publishToolStarted(AgentStepRequest req, UUID toolCallId, LlmInputItem call) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("root_run_id", req.rootRunId().toString());
        data.put("run_id", req.runId().toString());
        data.put("agent_role", req.agentRole());
        data.put("tool_call_id", toolCallId.toString());
        data.put("parent_tool_call_id", null);
        data.put("tool_name", call.name());
        data.put("arguments_preview", preview(call.arguments(), 240));
        eventPublisher.publishRunEvent(req.rootRunId(), RunEventType.RUN_TOOL_STARTED, toJson(data));
    }

    private void publishToolFinished(
            AgentStepRequest req, UUID toolCallId, LlmInputItem call, ToolResult result, long durationMs) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("root_run_id", req.rootRunId().toString());
        data.put("run_id", req.runId().toString());
        data.put("agent_role", req.agentRole());
        data.put("tool_call_id", toolCallId.toString());
        data.put("tool_name", call.name());
        data.put("status", result.error() ? "failed" : "succeeded");
        data.put("duration_ms", durationMs);
        data.put("result_preview", preview(result.output(), 240));
        eventPublisher.publishRunEvent(req.rootRunId(), RunEventType.RUN_TOOL_FINISHED, toJson(data));
    }

    private void publishMessageCompleted(AgentStepRequest req, Message msg, List<Map<String, Object>> parts) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("run_id", req.runId().toString());
        data.put("message_id", msg.id().toString());
        data.put("seq", msg.seq());
        data.put("parts", parts);
        eventPublisher.publishRunEvent(req.rootRunId(), RunEventType.RUN_MESSAGE_COMPLETED, toJson(data));
    }

    private String toJson(Object obj) {
        return mapper.writeValueAsString(obj);
    }

    private static String preview(String s, int maxLen) {
        if (s == null) {
            return "";
        }
        return s.length() <= maxLen ? s : s.substring(0, maxLen) + "...";
    }

    private record ExecutedToolCall(UUID toolCallId, LlmInputItem call, ToolResult result, long durationMs) {
    }
}
