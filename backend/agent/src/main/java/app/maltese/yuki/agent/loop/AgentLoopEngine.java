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
import app.maltese.yuki.domain.billing.InsufficientCreditsException;
import app.maltese.yuki.domain.assistant.MessageRole;
import app.maltese.yuki.domain.assistant.MessageSenderType;
import app.maltese.yuki.domain.assistant.NewAssistantMessage;
import app.maltese.yuki.domain.browser.BrowserLockPort;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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

    private static final Logger log = LoggerFactory.getLogger(AgentLoopEngine.class);

    private static final String MEMORY_GUIDELINES = """
            Memory guidelines:
            - Call memory_graph_upsert selectively for durable people, projects, preferences, decisions,
              identifiers, and state changes (pass supersedesEdgeIds when replacing outdated facts and
              include multilingual aliases). Do not persist chitchat or transient debugging steps.
            - Call memory_record_episode when a substantive topic or task wraps up.
            - For past context, search Neo4j via memory_graph_search first, then use context_history_fetch,
              context_item_read, or context_grep (passing Chinese/English/Pinyin/alias variants in patterns[]).
            """;

    private static final String DEFAULT_INSTRUCTIONS = """
            You are Yuki, a helpful, attentive personal AI assistant.
            Use the send_message tool to send messages to the user, use workspace and memory tools when needed,
            and respect all user preferences and safety constraints.
            """ + MEMORY_GUIDELINES;

    private static final java.util.Set<String> NON_INDEXED_RETRIEVAL_TOOLS = java.util.Set.of(
            "memory_graph_search",
            "memory_graph_upsert",
            "memory_graph_invalidate",
            "memory_record_episode",
            "context_history_fetch",
            "context_item_read",
            "context_grep");

    private static final int MAX_SEARCH_TEXT_CHARS = 32_768;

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
    private final BrowserLockPort browserLockPort;
    private final AgentStepSupport stepSupport;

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
        this(assistantRepository, userAccountRepository, agentRunRepository, contextRepository,
                contextAssembler, reminderBuilder, contextCompactor, llmClient, toolDispatcher,
                wsPublisher, cancellationPort, codec, mapper, clock,
                systemSettingsRepository, modelCatalogRepository, null);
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
            ModelCatalogRepository modelCatalogRepository,
            BrowserLockPort browserLockPort) {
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
        this.browserLockPort = browserLockPort;
        this.stepSupport = new AgentStepSupport(
                modelCatalogRepository, this.wsPublisher, this.mapper, DEFAULT_INSTRUCTIONS, MEMORY_GUIDELINES);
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
        boolean browserTakeoverActive = browserLockPort != null
                && browserLockPort.isTakeoverLocked(req.assistantId());
        ReminderOutput reminder = reminderBuilder.build(new ReminderInput(
                req.userId(),
                req.assistantId(),
                timezone,
                clock.instant(),
                req.stepNo(),
                req.softWarnStep(),
                lastInjectedCoreRev,
                req.steeringMessages(),
                req.scheduleNotice(),
                browserTakeoverActive));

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
            // Rebuild reminder against the new epoch's baselineCoreRev so pre-compaction L1 deltas are never duplicated.
            long postCompactCoreRev = findLatestInjectedCoreRev(assembled);
            reminder = reminderBuilder.build(new ReminderInput(
                    req.userId(),
                    req.assistantId(),
                    timezone,
                    clock.instant(),
                    req.stepNo(),
                    req.softWarnStep(),
                    postCompactCoreRev,
                    req.steeringMessages(),
                    req.scheduleNotice(),
                    browserTakeoverActive));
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
            String searchText = (type == ContextItemType.FUNCTION_CALL
                    && NON_INDEXED_RETRIEVAL_TOOLS.contains(outItem.name()))
                    ? ""
                    : capSearchText(ContextItemCodec.extractSearchText(outItem));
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
            List<LlmContentPart> inspectParts = toInspectMediaParts(etc.result());
            LlmInputItem outputItem = inspectParts.isEmpty()
                    ? LlmInputItem.functionCallOutput(etc.call().callId(), etc.result().output())
                    : LlmInputItem.functionCallOutput(etc.call().callId(), etc.result().output(), inspectParts);
            String payload = codec.encode(outputItem);
            String outputSearchText = NON_INDEXED_RETRIEVAL_TOOLS.contains(etc.call().name())
                    ? ""
                    : capSearchText(etc.result().output());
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
        appendToolCallOutput(
                userId, assistantId, runId, epoch, stepNo, providerCallId,
                result.output(), toInspectMediaParts(result));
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
        appendToolCallOutput(userId, assistantId, runId, epoch, stepNo, providerCallId, output, List.of());
    }

    public void appendToolCallOutput(
            UUID userId,
            UUID assistantId,
            UUID runId,
            int epoch,
            int stepNo,
            String providerCallId,
            String output,
            List<LlmContentPart> mediaParts) {
        List<LlmContentPart> safeParts = mediaParts == null ? List.of() : mediaParts;
        LlmInputItem outputItem = safeParts.isEmpty()
                ? LlmInputItem.functionCallOutput(providerCallId, output == null ? "" : output)
                : LlmInputItem.functionCallOutput(providerCallId, output == null ? "" : output, safeParts);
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

    private static List<LlmContentPart> toInspectMediaParts(ToolResult result) {
        if (result == null || result.error()) {
            return List.of();
        }
        var refs = result.resolvedInspectMedia();
        if (refs.isEmpty()) {
            return List.of();
        }
        List<LlmContentPart> parts = new ArrayList<>(refs.size());
        for (var ref : refs) {
            parts.add(LlmContentPart.inputMediaAsset(ref.assetId(), ref.mimeType(), ref.filename(), ref.detail()));
        }
        return parts;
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
        SubAgentExecutor executor = new SubAgentExecutor(
                assistantRepository,
                agentRunRepository,
                llmClient,
                toolDispatcher,
                systemSettingsRepository,
                wsPublisher,
                cancellationPort,
                mapper,
                this::resolveChatModel,
                this::resolveReasoningEffort);
        return executor.execute(
                userId, assistantId, rootRunId, subRunId, parentEpoch,
                goal, subSystemPrompt, allowedTools, maxSteps, heartbeat);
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
        return stepSupport.resolveInstructions(req, assistant);
    }

    private String extractUserTimezone(UserAccount user) {
        return stepSupport.extractUserTimezone(user);
    }

    private String resolveChatModel(Assistant assistant, SystemSettings settings) {
        return stepSupport.resolveChatModel(assistant, settings);
    }

    private ReasoningEffort resolveReasoningEffort(RawJson modelConfig, SystemSettings settings) {
        return stepSupport.resolveReasoningEffort(modelConfig, settings);
    }

    private static long findLatestInjectedCoreRev(AssembledContext assembled) {
        return AgentStepSupport.findLatestInjectedCoreRev(assembled);
    }

    private static boolean shouldPersistReminder(AgentStepRequest req, ReminderOutput reminder) {
        return AgentStepSupport.shouldPersistReminder(req, reminder);
    }

    private static boolean isInsufficientCredits(IllegalStateException ex) {
        return AgentStepSupport.isInsufficientCredits(ex);
    }

    private void publishStatus(AgentStepRequest req, AssistantStatus status) {
        stepSupport.publishStatus(req, status);
    }

    private void publishToolStarted(AgentStepRequest req, UUID toolCallId, LlmInputItem call) {
        stepSupport.publishToolStarted(req, toolCallId, call);
    }

    private void publishToolFinished(
            AgentStepRequest req, UUID toolCallId, LlmInputItem call, ToolResult result, long durationMs) {
        stepSupport.publishToolFinished(req, toolCallId, call, result, durationMs);
    }

    private void publishMessageCreated(AgentStepRequest req, AssistantMessage msg, List<Map<String, Object>> parts) {
        stepSupport.publishMessageCreated(req, msg, parts);
    }

    private String toJson(Object obj) {
        return stepSupport.toJson(obj);
    }

    private static String capSearchText(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        if (raw.length() <= MAX_SEARCH_TEXT_CHARS) {
            return raw;
        }
        int headChars = (MAX_SEARCH_TEXT_CHARS * 3) / 4;
        int tailChars = MAX_SEARCH_TEXT_CHARS - headChars - 1;
        return raw.substring(0, headChars) + "\n" + raw.substring(raw.length() - tailChars);
    }

    private record ExecutedToolCall(UUID toolCallId, LlmInputItem call, ToolResult result, long durationMs) {
    }
}
