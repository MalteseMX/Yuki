package app.maltese.yuki.agent.loop;

import app.maltese.yuki.common.id.UuidV7;
import app.maltese.yuki.agent.context.AssembledContext;
import app.maltese.yuki.agent.context.CompactionResult;
import app.maltese.yuki.agent.context.ContextAssembler;
import app.maltese.yuki.agent.context.ContextCompactor;
import app.maltese.yuki.agent.context.ContextItemCodec;
import app.maltese.yuki.agent.context.ReminderBuilder;
import app.maltese.yuki.agent.context.ReminderInput;
import app.maltese.yuki.agent.context.ReminderOutput;
import app.maltese.yuki.common.text.TokenEstimator;
import app.maltese.yuki.domain.account.UserAccount;
import app.maltese.yuki.domain.account.UserAccountRepository;
import app.maltese.yuki.domain.agent.AgentRunRepository;
import app.maltese.yuki.domain.agent.ContextItemType;
import app.maltese.yuki.domain.agent.ContextRepository;
import app.maltese.yuki.domain.agent.NewContextItem;
import app.maltese.yuki.domain.agent.RunCancellationPort;
import app.maltese.yuki.domain.agent.WsEventPublisher;
import app.maltese.yuki.domain.agent.WsEventType;
import app.maltese.yuki.domain.assistant.Assistant;
import app.maltese.yuki.domain.assistant.AssistantMessage;
import app.maltese.yuki.domain.assistant.AssistantRepository;
import app.maltese.yuki.domain.assistant.AssistantStatus;
import app.maltese.yuki.domain.assistant.MessageRole;
import app.maltese.yuki.domain.assistant.MessageSenderType;
import app.maltese.yuki.domain.assistant.NewAssistantMessage;
import app.maltese.yuki.domain.catalog.ModelCatalogRepository;
import app.maltese.yuki.domain.catalog.ProviderModel;
import app.maltese.yuki.domain.llm.LlmClient;
import app.maltese.yuki.domain.llm.LlmContentPart;
import app.maltese.yuki.domain.llm.LlmInputItem;
import app.maltese.yuki.domain.llm.LlmRequest;
import app.maltese.yuki.domain.llm.LlmResponse;
import app.maltese.yuki.domain.llm.LlmStreamListener;
import app.maltese.yuki.domain.settings.SystemSettings;
import app.maltese.yuki.domain.settings.SystemSettingsRepository;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.RawJson;
import app.maltese.yuki.domain.shared.PlatformLimits;
import app.maltese.yuki.domain.shared.ReasoningEffort;
import app.maltese.yuki.domain.tool.SubAgentToolPolicy;
import app.maltese.yuki.domain.tool.ToolDispatcher;
import app.maltese.yuki.domain.tool.ToolExecContext;
import app.maltese.yuki.domain.tool.ToolResult;
import app.maltese.yuki.domain.tool.ToolSpec;
import tools.jackson.databind.JsonNode;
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
 * Core 6-step cognitive loop engine executing one durable iteration at a time for a personal Assistant:
 * <ol>
 *   <li>Assemble active per-assistant L0 context window (preserving encrypted reasoning & Base64 images).</li>
 *   <li>Build dynamic system reminder (local time, per-assistant L1 delta, schedule notice, steering, soft step warn).</li>
 *   <li>Run synchronous 80% compaction if needed and reload the new epoch window.</li>
 *   <li>Call stateless OpenAI Responses API with activity heartbeats & fast-path cancellation checks.</li>
 *   <li>Execute tool calls concurrently on Java 21 virtual threads via {@link ToolDispatcher} (including {@code send_message}).</li>
 *   <li>Persist context items, fallback direct message (if model answered without calling {@code send_message}), and run progress.</li>
 * </ol>
 */
public final class AgentLoopEngine {

    private static final String DEFAULT_INSTRUCTIONS = """
            You are Yuki, a helpful, attentive personal AI assistant.
            Use the send_message tool to send messages to the user, use workspace and memory tools when needed,
            and respect all user preferences and safety constraints.
            Memory guidelines:
            - Call memory_graph_upsert selectively for durable people, projects, preferences, decisions,
              identifiers, and state changes (pass supersedesEdgeIds when replacing outdated facts and
              include multilingual aliases). Do not persist chitchat or transient debugging steps.
            - Call memory_record_episode when a substantive topic or task wraps up.
            - For past context, search Neo4j via memory_graph_search first, then use context_history_fetch,
              context_item_read, or context_grep (passing Chinese/English/Pinyin/alias variants in patterns[]).
            """;

    private static final java.util.Set<String> NON_INDEXED_RETRIEVAL_TOOLS = java.util.Set.of(
            "memory_graph_search",
            "context_history_fetch",
            "context_item_read",
            "context_grep");

    private final AssistantRepository assistantRepository;
    private final UserAccountRepository userAccountRepository;
    private final AgentRunRepository agentRunRepository;
    private final ContextRepository contextRepository;
    private final ContextAssembler contextAssembler;
    private final ReminderBuilder reminderBuilder;
    private final ContextCompactor contextCompactor;
    private final LlmClient llmClient;
    private final ToolDispatcher toolDispatcher;
    private final WsEventPublisher wsPublisher;
    private final RunCancellationPort cancellationPort;
    private final ContextItemCodec codec;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final SystemSettingsRepository systemSettingsRepository;
    private final ModelCatalogRepository modelCatalogRepository;

    public AgentLoopEngine(
            AssistantRepository assistantRepository,
            UserAccountRepository userAccountRepository,
            AgentRunRepository agentRunRepository,
            ContextRepository contextRepository,
            ContextAssembler contextAssembler,
            ReminderBuilder reminderBuilder,
            ContextCompactor contextCompactor,
            LlmClient llmClient,
            ToolDispatcher toolDispatcher,
            WsEventPublisher wsPublisher,
            RunCancellationPort cancellationPort,
            ContextItemCodec codec,
            ObjectMapper mapper,
            Clock clock) {
        this(assistantRepository, userAccountRepository, agentRunRepository, contextRepository,
                contextAssembler, reminderBuilder, contextCompactor, llmClient, toolDispatcher,
                wsPublisher, cancellationPort, codec, mapper, clock, null, null);
    }

    public AgentLoopEngine(
            AssistantRepository assistantRepository,
            UserAccountRepository userAccountRepository,
            AgentRunRepository agentRunRepository,
            ContextRepository contextRepository,
            ContextAssembler contextAssembler,
            ReminderBuilder reminderBuilder,
            ContextCompactor contextCompactor,
            LlmClient llmClient,
            ToolDispatcher toolDispatcher,
            WsEventPublisher wsPublisher,
            RunCancellationPort cancellationPort,
            ContextItemCodec codec,
            ObjectMapper mapper,
            Clock clock,
            SystemSettingsRepository systemSettingsRepository,
            ModelCatalogRepository modelCatalogRepository) {
        this.assistantRepository = DomainPreconditions.requireNonNull(assistantRepository, "assistantRepository");
        this.userAccountRepository = DomainPreconditions.requireNonNull(userAccountRepository, "userAccountRepository");
        this.agentRunRepository = DomainPreconditions.requireNonNull(agentRunRepository, "agentRunRepository");
        this.contextRepository = DomainPreconditions.requireNonNull(contextRepository, "contextRepository");
        this.contextAssembler = DomainPreconditions.requireNonNull(contextAssembler, "contextAssembler");
        this.reminderBuilder = DomainPreconditions.requireNonNull(reminderBuilder, "reminderBuilder");
        this.contextCompactor = DomainPreconditions.requireNonNull(contextCompactor, "contextCompactor");
        this.llmClient = DomainPreconditions.requireNonNull(llmClient, "llmClient");
        this.toolDispatcher = DomainPreconditions.requireNonNull(toolDispatcher, "toolDispatcher");
        this.wsPublisher = wsPublisher == null ? WsEventPublisher.noop() : wsPublisher;
        this.cancellationPort = cancellationPort == null ? RunCancellationPort.noop() : cancellationPort;
        this.codec = codec == null ? new ContextItemCodec(mapper) : codec;
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
        this.clock = clock == null ? Clock.systemUTC() : clock;
        this.systemSettingsRepository = systemSettingsRepository;
        this.modelCatalogRepository = modelCatalogRepository;
    }

    public AgentStepResult executeStep(AgentStepRequest req, Runnable heartbeat) {
        DomainPreconditions.requireNonNull(req, "req");
        Runnable safeHeartbeat = heartbeat == null ? () -> {
        } : heartbeat;

        Assistant assistant = assistantRepository.findById(req.userId(), req.assistantId())
                .orElseThrow(() -> new IllegalStateException("assistant not found: " + req.assistantId()));
        int epoch = assistant.currentEpoch();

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

        // Assemble active per-assistant L0 context window.
        AssembledContext assembled = contextAssembler.assemble(req.userId(), req.assistantId(), epoch);

        // Build dynamic system reminder (time, per-assistant L1 delta, schedule, steering, soft step warn).
        String timezone = extractUserTimezone(userAccountRepository.findById(req.userId()).orElse(null));
        long lastInjectedCoreRev = findLatestInjectedCoreRev(assembled);
        ReminderOutput reminder = reminderBuilder.build(new ReminderInput(
                req.userId(),
                req.assistantId(),
                timezone,
                clock.instant(),
                req.stepNo(),
                req.softWarnStep(),
                lastInjectedCoreRev,
                req.steeringMessages(),
                req.scheduleNotice()));

        // Run synchronous 80% self-compaction if over threshold.
        int projectedTokens = assembled.estimatedTokens() + reminder.estimatedTokens();
        AssembledContext projected = new AssembledContext(
                assembled.epoch(),
                assembled.checkpoint(),
                assembled.persistedItems(),
                assembled.llmInputItems(),
                projectedTokens);
        if (PlatformLimits.shouldCompact(projectedTokens, req.maxInputTokens(), req.compactRatio())) {
            publishStatus(req, AssistantStatus.COMPACTING);
        }
        Optional<CompactionResult> compacted = contextCompactor.compactIfNeeded(
                assistant,
                projected,
                req.runId(),
                req.stepNo(),
                req.maxInputTokens(),
                req.compactRatio(),
                false);
        if (compacted.isPresent()) {
            epoch = compacted.get().newEpoch();
            assembled = contextAssembler.assemble(req.userId(), req.assistantId(), epoch);
        }

        // Call stateless LLM via streaming Responses API.
        publishStatus(req, AssistantStatus.TYPING);
        List<LlmInputItem> inputItems = new ArrayList<>(assembled.llmInputItems().size() + 1);
        inputItems.addAll(assembled.llmInputItems());
        inputItems.add(reminder.inputItem());

        List<ToolSpec> tools = toolDispatcher.listAvailableTools(req.userId(), req.agentRole());
        if (!req.allowedTools().isEmpty()) {
            tools = tools.stream()
                    .filter(t -> req.allowedTools().contains(t.name()))
                    .toList();
        }
        String instructions = resolveInstructions(req, assistant);
        SystemSettings settings = systemSettingsRepository == null ? null : systemSettingsRepository.load();
        String resolvedModel = resolveChatModel(assistant, settings);
        ReasoningEffort reasoningEffort = resolveReasoningEffort(assistant.modelConfig(), settings);

        LlmRequest llmRequest = new LlmRequest(
                resolvedModel,
                instructions,
                inputItems,
                tools,
                req.maxOutputTokens(),
                reasoningEffort,
                "yuki:" + req.assistantId() + ":e" + epoch,
                true,
                req.userId(),
                req.assistantId(),
                req.runId(),
                req.stepNo(),
                "chat",
                true,
                req.runId() + ":step:" + req.stepNo(),
                req.rootRunId(),
                req.parentRunId(),
                req.agentRole());

        LlmResponse response;
        try {
            response = llmClient.streamResponse(llmRequest, new LlmStreamListener() {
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

        List<LlmInputItem> functionCalls = new ArrayList<>();
        StringBuilder assistantText = new StringBuilder();
        for (LlmInputItem outItem : response.outputItems()) {
            switch (outItem.type()) {
                case "message" -> {
                    for (LlmContentPart cp : outItem.content()) {
                        if (cp.text() != null && !cp.text().isEmpty()) {
                            if (!assistantText.isEmpty()) {
                                assistantText.append('\n');
                            }
                            assistantText.append(cp.text());
                        }
                    }
                }
                case "function_call" -> functionCalls.add(outItem);
                default -> {
                }
            }
        }

        // Execute tool calls concurrently on Java 21 virtual threads, preserving declaration order.
        List<ExecutedToolCall> executedTools = List.of();
        if (!functionCalls.isEmpty()) {
            publishStatus(req, AssistantStatus.RUNNING_TOOL);
            try {
                executedTools = executeToolsConcurrently(req, epoch, functionCalls, safeHeartbeat);
            } catch (RunCancelledException cancelled) {
                return AgentStepResult.terminal(
                        AgentStepOutcome.CANCELLED, req.stepNo(), epoch, "RUN_CANCELLED", cancelled.getMessage());
            }
        }

        // Persist context items, fallback bubble if needed, and run progress.
        List<NewContextItem> toPersist = new ArrayList<>();
        if (shouldPersistReminder(req, reminder)) {
            String reminderPayload = codec.encode(reminder.inputItem());
            toPersist.add(new NewContextItem(
                    req.userId(),
                    req.assistantId(),
                    req.runId(),
                    epoch,
                    req.stepNo(),
                    ContextItemType.SYSTEM_REMINDER,
                    null,
                    reminder.injectedCoreRev(),
                    reminderPayload,
                    "",
                    reminder.estimatedTokens()));
        }

        UUID persistedMessageId = null;
        Long persistedMessageSeq = null;
        boolean usedSendMessageTool = executedTools.stream()
                .anyMatch(etc -> "send_message".equals(etc.call().name()) && !etc.result().error());
        // If main assistant answered directly in plain text without calling send_message, deliver a bubble.
        if (req.depth() == 0 && !usedSendMessageTool && functionCalls.isEmpty() && !assistantText.toString().isBlank()) {
            String text = assistantText.toString().trim();
            List<Map<String, Object>> parts = List.of(Map.of("type", "text", "text", text));
            AssistantMessage savedMsg = assistantRepository.appendMessage(new NewAssistantMessage(
                    req.userId(),
                    req.assistantId(),
                    null,
                    MessageRole.ASSISTANT,
                    MessageSenderType.SYSTEM,
                    req.runId(),
                    null,
                    text,
                    new RawJson(mapper.writeValueAsString(parts)),
                    null));
            persistedMessageId = savedMsg.id();
            persistedMessageSeq = savedMsg.seq();
            publishMessageCreated(req, savedMsg, parts);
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
                    req.assistantId(),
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

        List<AgentStepResult.PendingToolCallApproval> pendingApprovals = new ArrayList<>();
        AgentStepResult.PendingSubAgentSpawn pendingSubAgentSpawn = null;

        for (ExecutedToolCall etc : executedTools) {
            if (etc.result().isAwaitingApproval()) {
                pendingApprovals.add(new AgentStepResult.PendingToolCallApproval(
                        etc.call().callId(), etc.result().pendingApproval()));
                continue;
            }
            if (etc.result().isSpawningSubAgents() && pendingSubAgentSpawn == null) {
                pendingSubAgentSpawn = new AgentStepResult.PendingSubAgentSpawn(
                        etc.call().callId(), etc.toolCallId(), etc.result().subAgentPlan());
                continue;
            }
            LlmInputItem outputItem = LlmInputItem.functionCallOutput(etc.call().callId(), etc.result().output());
            String payload = codec.encode(outputItem);
            String outputSearchText = NON_INDEXED_RETRIEVAL_TOOLS.contains(etc.call().name())
                    ? ""
                    : etc.result().output();
            toPersist.add(new NewContextItem(
                    req.userId(),
                    req.assistantId(),
                    req.runId(),
                    epoch,
                    req.stepNo(),
                    ContextItemType.FUNCTION_CALL_OUTPUT,
                    null,
                    null,
                    payload,
                    outputSearchText,
                    TokenEstimator.estimateText(payload)));
        }

        contextRepository.appendItems(toPersist);
        agentRunRepository.recordStepProgress(req.runId(), req.stepNo(), response.usage());

        AgentStepOutcome outcome;
        if (!pendingApprovals.isEmpty()) {
            outcome = AgentStepOutcome.AWAITING_APPROVAL;
        } else if (pendingSubAgentSpawn != null) {
            outcome = AgentStepOutcome.SPAWN_SUBAGENTS;
        } else if (functionCalls.isEmpty()) {
            outcome = AgentStepOutcome.COMPLETED;
        } else {
            outcome = AgentStepOutcome.CONTINUE_TOOL_LOOP;
        }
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
                null,
                pendingApprovals,
                pendingSubAgentSpawn);
    }

    /**
     * Executes a previously user-approved tool call (skipping re-escalation after SHA-256 verification
     * inside {@code execution}) and persists its {@code FUNCTION_CALL_OUTPUT} into active L0 context.
     */
    public ToolResult executeApprovedTool(
            UUID userId,
            UUID assistantId,
            UUID rootRunId,
            UUID runId,
            int epoch,
            int stepNo,
            UUID approvalId,
            UUID toolCallId,
            String providerCallId,
            String toolName,
            String argumentsJson,
            String recentGoal,
            int callIndex) {
        ToolExecContext execCtx = new ToolExecContext(
                userId, assistantId, rootRunId, runId, 0, epoch, stepNo,
                toolCallId == null ? UuidV7.next() : toolCallId,
                "main", recentGoal, java.util.Set.of(), approvalId);
        ToolResult result;
        try {
            result = toolDispatcher.execute(execCtx, toolName, argumentsJson, callIndex);
        } catch (RuntimeException ex) {
            result = ToolResult.failed("Approved tool execution failed: " + ex.getMessage());
        }
        appendToolCallOutput(userId, assistantId, runId, epoch, stepNo, providerCallId, result.output());
        return result;
    }

    /**
     * Persists a deferred {@code FUNCTION_CALL_OUTPUT} (e.g., rejected/expired approval or aggregated
     * sub-agent fan-in summary) into the parent assistant's active L0 context window.
     */
    public void appendToolCallOutput(
            UUID userId,
            UUID assistantId,
            UUID runId,
            int epoch,
            int stepNo,
            String providerCallId,
            String output) {
        LlmInputItem outputItem = LlmInputItem.functionCallOutput(providerCallId, output == null ? "" : output);
        String payload = codec.encode(outputItem);
        contextRepository.appendItems(List.of(new NewContextItem(
                userId,
                assistantId,
                runId,
                epoch,
                stepNo,
                ContextItemType.FUNCTION_CALL_OUTPUT,
                null,
                null,
                payload,
                output == null ? "" : output,
                TokenEstimator.estimateText(payload))));
    }

    public record SubAgentExecutionOutcome(
            boolean completed,
            String summary,
            String error,
            int stepsExecuted,
            String requestedPermissionTool,
            String requestedPermissionReason
    ) {
    }

    /**
     * Runs an isolated depth=1 sub-agent loop in ephemeral memory so scratchpad turns never pollute
     * the parent assistant's L0 context window or chat timeline, while billing/runs attribute to
     * {@code rootRunId}.
     */
    public SubAgentExecutionOutcome executeIsolatedSubAgent(
            UUID userId,
            UUID assistantId,
            UUID rootRunId,
            UUID subRunId,
            int parentEpoch,
            String goal,
            String subSystemPrompt,
            java.util.Set<String> allowedTools,
            int maxSteps,
            Runnable heartbeat) {
        Runnable safeHeartbeat = heartbeat == null ? () -> {
        } : heartbeat;
        Assistant assistant = assistantRepository.findById(userId, assistantId)
                .orElseThrow(() -> new IllegalStateException("assistant not found: " + assistantId));
        int boundedSteps = Math.max(1, Math.min(15, maxSteps <= 0 ? 6 : maxSteps));

        List<ToolSpec> availableTools = toolDispatcher.listAvailableTools(userId, "subagent").stream()
                .filter(t -> !isForbiddenForSubAgent(t.name()))
                .filter(t -> allowedTools == null || allowedTools.isEmpty() || allowedTools.contains(t.name()))
                .toList();
        java.util.Set<String> effectiveAllowlist = availableTools.stream()
                .map(ToolSpec::name)
                .collect(java.util.stream.Collectors.toUnmodifiableSet());

        String instructions = (subSystemPrompt == null || subSystemPrompt.isBlank())
                ? "You are a focused temporary sub-agent working for the main assistant. "
                  + "Complete the assigned subtask using only your allowed tools and return a concise factual summary. "
                  + "Never attempt to message the user directly or modify core memory."
                : subSystemPrompt;

        List<LlmInputItem> history = new ArrayList<>();
        history.add(LlmInputItem.userText("Sub-agent task goal:\n" + goal));

        int totalToolCalls = 0;
        String lastText = "";
        for (int step = 1; step <= boundedSteps; step++) {
            safeHeartbeat.run();
            if (cancellationPort.isCancelled(subRunId) || cancellationPort.isCancelled(rootRunId)) {
                return new SubAgentExecutionOutcome(false, "", "Cancelled by parent run", step - 1, null, null);
            }

            SystemSettings settings = systemSettingsRepository == null ? null : systemSettingsRepository.load();
            LlmRequest llmReq = new LlmRequest(
                    resolveChatModel(assistant, settings),
                    instructions,
                    List.copyOf(history),
                    availableTools,
                    4096,
                    resolveReasoningEffort(assistant.modelConfig(), settings),
                    "yuki:sub:" + subRunId,
                    false,
                    userId,
                    assistantId,
                    subRunId,
                    step,
                    "subagent",
                    true,
                    subRunId + ":step:" + step,
                    rootRunId,
                    rootRunId,
                    "subagent");
            LlmStreamListener subAgentHeartbeatListener = new LlmStreamListener() {
                private long lastHeartbeatNanos = System.nanoTime();

                private void pulse() {
                    long nowNanos = System.nanoTime();
                    if (nowNanos - lastHeartbeatNanos >= 5_000_000_000L) {
                        lastHeartbeatNanos = nowNanos;
                        safeHeartbeat.run();
                    }
                }

                @Override
                public void onTextDelta(String delta) {
                    pulse();
                }

                @Override
                public void onReasoningDelta(String delta) {
                    pulse();
                }

                @Override
                public void onItemDone(LlmInputItem item) {
                    pulse();
                }

                @Override
                public void onHeartbeat() {
                    lastHeartbeatNanos = System.nanoTime();
                    safeHeartbeat.run();
                }
            };
            LlmResponse resp = llmClient.streamResponse(llmReq, subAgentHeartbeatListener);
            agentRunRepository.recordStepProgress(subRunId, step, resp.usage());

            List<LlmInputItem> calls = new ArrayList<>();
            StringBuilder stepText = new StringBuilder();
            for (LlmInputItem out : resp.outputItems()) {
                history.add(out);
                if ("message".equals(out.type())) {
                    for (LlmContentPart cp : out.content()) {
                        if (cp.text() != null && !cp.text().isEmpty()) {
                            if (!stepText.isEmpty()) {
                                stepText.append('\n');
                            }
                            stepText.append(cp.text());
                        }
                    }
                } else if ("function_call".equals(out.type())) {
                    calls.add(out);
                }
            }
            if (!stepText.isEmpty()) {
                lastText = stepText.toString().trim();
            }
            if (calls.isEmpty()) {
                return new SubAgentExecutionOutcome(true, lastText, "", step, null, null);
            }

            for (LlmInputItem call : calls) {
                safeHeartbeat.run();
                if (cancellationPort.isCancelled(subRunId) || cancellationPort.isCancelled(rootRunId)) {
                    return new SubAgentExecutionOutcome(false, "", "Cancelled by parent run", step, null, null);
                }
                if (isForbiddenForSubAgent(call.name())
                        || (!effectiveAllowlist.isEmpty() && !effectiveAllowlist.contains(call.name()))) {
                    String reason = "Sub-agent attempted tool outside granted scope: " + call.name();
                    publishSubAgentPermissionRequested(userId, assistantId, rootRunId, subRunId, call.name(), reason);
                    return new SubAgentExecutionOutcome(false, lastText, reason, step, call.name(), reason);
                }
                ToolExecContext ctx = new ToolExecContext(
                        userId, assistantId, rootRunId, subRunId, 1, parentEpoch, step,
                        UuidV7.next(), "subagent", goal, effectiveAllowlist, null);
                ToolResult tr = toolDispatcher.execute(ctx, call.name(), call.arguments(), totalToolCalls++);
                history.add(LlmInputItem.functionCallOutput(call.callId(), tr.output()));
            }
        }
        return new SubAgentExecutionOutcome(
                true,
                lastText.isBlank() ? "Sub-agent reached step budget (" + boundedSteps + ") without final text." : lastText,
                "",
                boundedSteps,
                null,
                null);
    }

    private static boolean isForbiddenForSubAgent(String toolName) {
        return SubAgentToolPolicy.isForbidden(toolName);
    }

    private void publishSubAgentPermissionRequested(
            UUID userId, UUID assistantId, UUID rootRunId, UUID subRunId, String toolName, String reason) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("rootRunId", rootRunId.toString());
        data.put("runId", subRunId.toString());
        data.put("toolName", toolName);
        data.put("reason", reason);
        wsPublisher.publishToUser(userId, assistantId, WsEventType.SUBAGENT_PERMISSION_REQUESTED,
                mapper.writeValueAsString(data));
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
                final UUID toolCallId = UuidV7.next();
                Callable<ExecutedToolCall> task = () -> {
                    if (cancellationPort.isCancelled(req.runId())
                            || cancellationPort.isCancelled(req.rootRunId())) {
                        throw new RunCancelledException("Run cancelled before tool execution");
                    }
                    publishToolStarted(req, toolCallId, call);
                    long startMs = System.currentTimeMillis();
                    ToolExecContext execCtx = new ToolExecContext(
                            req.userId(),
                            req.assistantId(),
                            req.rootRunId(),
                            req.runId(),
                            req.depth(),
                            epoch,
                            req.stepNo(),
                            toolCallId,
                            req.agentRole(),
                            req.recentGoal(),
                            req.allowedTools(),
                            null);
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

    private String resolveInstructions(AgentStepRequest req, Assistant assistant) {
        if (!req.instructions().isBlank()) {
            return req.instructions();
        }
        if (!assistant.systemPrompt().isBlank()) {
            return assistant.systemPrompt();
        }
        return DEFAULT_INSTRUCTIONS;
    }

    private String extractUserTimezone(UserAccount user) {
        if (user == null || user.settingsJson() == null) {
            return "Asia/Shanghai";
        }
        try {
            JsonNode node = mapper.readTree(user.settingsJson().raw());
            JsonNode tz = node.get("timezone");
            if (tz != null && !tz.isNull() && !tz.asString().isBlank()) {
                return tz.asString().trim();
            }
        } catch (RuntimeException ignored) {
        }
        return "Asia/Shanghai";
    }

    private String resolveChatModel(Assistant assistant, SystemSettings settings) {
        List<ProviderModel> enabledChats = modelCatalogRepository == null
                ? List.of()
                : modelCatalogRepository.listModels(null, "chat", true);

        String assistantModel = assistant.modelName() == null ? "" : assistant.modelName().trim();
        if (!assistantModel.isEmpty()) {
            if (enabledChats.isEmpty() || containsModel(enabledChats, assistantModel)) {
                return assistantModel;
            }
        }

        String globalDefault = (settings == null || settings.defaultModel() == null)
                ? ""
                : settings.defaultModel().trim();
        if (!globalDefault.isEmpty()) {
            if (enabledChats.isEmpty() || containsModel(enabledChats, globalDefault)) {
                return globalDefault;
            }
        }

        for (ProviderModel pm : enabledChats) {
            if (pm.isDefault()) {
                return pm.modelId();
            }
        }
        if (!enabledChats.isEmpty()) {
            return enabledChats.getFirst().modelId();
        }
        return !globalDefault.isEmpty() ? globalDefault : assistantModel;
    }

    private static boolean containsModel(List<ProviderModel> models, String modelId) {
        for (ProviderModel pm : models) {
            if (pm.enabled() && modelId.equals(pm.modelId())) {
                return true;
            }
        }
        return false;
    }

    private ReasoningEffort resolveReasoningEffort(RawJson modelConfig, SystemSettings settings) {
        if (modelConfig != null) {
            try {
                JsonNode node = mapper.readTree(modelConfig.raw());
                JsonNode eff = node.get("reasoningEffort");
                if (eff == null || eff.isNull()) {
                    eff = node.get("reasoning_effort");
                }
                if (eff != null && !eff.isNull() && !eff.asString().isBlank()) {
                    return parseEffort(eff.asString(), ReasoningEffort.MEDIUM);
                }
            } catch (RuntimeException ignored) {
            }
        }
        if (settings != null && settings.defaultReasoningEffort() != null && !settings.defaultReasoningEffort().isBlank()) {
            return parseEffort(settings.defaultReasoningEffort(), ReasoningEffort.MEDIUM);
        }
        return ReasoningEffort.MEDIUM;
    }

    private static ReasoningEffort parseEffort(String raw, ReasoningEffort fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT);
        if ("off".equals(normalized) || "none".equals(normalized)) {
            return ReasoningEffort.NONE;
        }
        try {
            return ReasoningEffort.fromWire(normalized);
        } catch (IllegalArgumentException ex) {
            return fallback;
        }
    }

    private static long findLatestInjectedCoreRev(AssembledContext assembled) {
        long rev = assembled.checkpoint() == null ? 0L : assembled.checkpoint().baselineCoreRev();
        for (var item : assembled.persistedItems()) {
            if (item.coreRevInjected() != null && item.coreRevInjected() > rev) {
                rev = item.coreRevInjected();
            }
        }
        return rev;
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

    private void publishStatus(AgentStepRequest req, AssistantStatus status) {
        if (req.depth() > 0) {
            return;
        }
        wsPublisher.publishToUser(
                req.userId(),
                req.assistantId(),
                WsEventType.ASSISTANT_STATUS,
                toJson(Map.of("status", status.wireValue())));
    }

    private void publishToolStarted(AgentStepRequest req, UUID toolCallId, LlmInputItem call) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("runId", req.runId().toString());
        data.put("toolCallId", toolCallId.toString());
        data.put("toolName", call.name());
        wsPublisher.publishToUser(req.userId(), req.assistantId(), WsEventType.RUN_TOOL_STARTED, toJson(data));
    }

    private void publishToolFinished(
            AgentStepRequest req, UUID toolCallId, LlmInputItem call, ToolResult result, long durationMs) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("runId", req.runId().toString());
        data.put("toolCallId", toolCallId.toString());
        data.put("toolName", call.name());
        data.put("status", result.error() ? "failed" : "succeeded");
        data.put("durationMs", durationMs);
        wsPublisher.publishToUser(req.userId(), req.assistantId(), WsEventType.RUN_TOOL_FINISHED, toJson(data));
    }

    private void publishMessageCreated(AgentStepRequest req, AssistantMessage msg, List<Map<String, Object>> parts) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", msg.id().toString());
        data.put("userId", msg.userId().toString());
        data.put("assistantId", msg.assistantId().toString());
        data.put("seq", msg.seq());
        data.put("clientMsgId", msg.clientMsgId());
        data.put("role", msg.role().wireValue());
        data.put("senderType", msg.senderType().wireValue());
        data.put("runId", msg.runId() == null ? null : msg.runId().toString());
        data.put("toolCallId", msg.toolCallId() == null ? null : msg.toolCallId().toString());
        data.put("contentText", msg.contentText());
        data.put("parts", parts);
        data.put("replyToSeq", msg.replyToSeq());
        data.put("createdAt", msg.createdAt().toString());
        data.put("updatedAt", msg.updatedAt().toString());
        wsPublisher.publishToUser(req.userId(), req.assistantId(), WsEventType.MESSAGE_CREATED, toJson(data));
    }

    private String toJson(Object obj) {
        return mapper.writeValueAsString(obj);
    }

    private record ExecutedToolCall(UUID toolCallId, LlmInputItem call, ToolResult result, long durationMs) {
    }
}
