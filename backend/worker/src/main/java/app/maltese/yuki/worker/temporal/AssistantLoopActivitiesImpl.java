package app.maltese.yuki.worker.temporal;

import app.maltese.yuki.common.id.UuidV7;
import app.maltese.yuki.agent.context.AssembledContext;
import app.maltese.yuki.agent.context.CompactionResult;
import app.maltese.yuki.agent.context.ContextAssembler;
import app.maltese.yuki.agent.context.ContextCompactor;
import app.maltese.yuki.agent.loop.AgentLoopEngine;
import app.maltese.yuki.agent.loop.AgentStepRequest;
import app.maltese.yuki.agent.loop.AgentStepResult;
import app.maltese.yuki.domain.agent.AgentRun;
import app.maltese.yuki.domain.agent.AgentRunRepository;
import app.maltese.yuki.domain.agent.AgentRunStatus;
import app.maltese.yuki.domain.agent.NewAgentRun;
import app.maltese.yuki.domain.agent.RunCancellationPort;
import app.maltese.yuki.domain.agent.TriggerType;
import app.maltese.yuki.domain.agent.WsEventPublisher;
import app.maltese.yuki.domain.agent.WsEventType;
import app.maltese.yuki.domain.assistant.Assistant;
import app.maltese.yuki.domain.assistant.AssistantRepository;
import app.maltese.yuki.domain.browser.BrowserLockPort;
import app.maltese.yuki.domain.browser.BrowserTakeoverRepository;
import app.maltese.yuki.domain.browser.BrowserTakeoverStatus;
import app.maltese.yuki.domain.settings.SystemSettings;
import app.maltese.yuki.domain.settings.SystemSettingsRepository;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.PlatformLimits;
import app.maltese.yuki.domain.shared.TokenUsage;
import app.maltese.yuki.domain.tool.SubAgentTaskSpec;
import io.temporal.activity.Activity;
import io.temporal.activity.ActivityExecutionContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public final class AssistantLoopActivitiesImpl implements AssistantLoopActivities {

    private final AgentLoopEngine engine;
    private final AgentRunRepository agentRunRepository;
    private final AssistantRepository assistantRepository;
    private final ContextAssembler contextAssembler;
    private final ContextCompactor contextCompactor;
    private final WsEventPublisher wsPublisher;
    private final RunCancellationPort cancellationPort;
    private final ObjectMapper mapper;
    private final SystemSettingsRepository systemSettingsRepository;
    private final BrowserLockPort browserLockPort;
    private final BrowserTakeoverRepository takeoverRepository;

    public AssistantLoopActivitiesImpl(
            AgentLoopEngine engine,
            AgentRunRepository agentRunRepository,
            AssistantRepository assistantRepository,
            ContextAssembler contextAssembler,
            ContextCompactor contextCompactor,
            WsEventPublisher wsPublisher,
            RunCancellationPort cancellationPort,
            ObjectMapper mapper) {
        this(engine, agentRunRepository, assistantRepository, contextAssembler,
                contextCompactor, wsPublisher, cancellationPort, mapper, null, null, null);
    }

    public AssistantLoopActivitiesImpl(
            AgentLoopEngine engine,
            AgentRunRepository agentRunRepository,
            AssistantRepository assistantRepository,
            ContextAssembler contextAssembler,
            ContextCompactor contextCompactor,
            WsEventPublisher wsPublisher,
            RunCancellationPort cancellationPort,
            ObjectMapper mapper,
            SystemSettingsRepository systemSettingsRepository) {
        this(engine, agentRunRepository, assistantRepository, contextAssembler,
                contextCompactor, wsPublisher, cancellationPort, mapper, systemSettingsRepository, null, null);
    }

    public AssistantLoopActivitiesImpl(
            AgentLoopEngine engine,
            AgentRunRepository agentRunRepository,
            AssistantRepository assistantRepository,
            ContextAssembler contextAssembler,
            ContextCompactor contextCompactor,
            WsEventPublisher wsPublisher,
            RunCancellationPort cancellationPort,
            ObjectMapper mapper,
            SystemSettingsRepository systemSettingsRepository,
            BrowserLockPort browserLockPort,
            BrowserTakeoverRepository takeoverRepository) {
        this.engine = DomainPreconditions.requireNonNull(engine, "engine");
        this.agentRunRepository = DomainPreconditions.requireNonNull(agentRunRepository, "agentRunRepository");
        this.assistantRepository = DomainPreconditions.requireNonNull(assistantRepository, "assistantRepository");
        this.contextAssembler = DomainPreconditions.requireNonNull(contextAssembler, "contextAssembler");
        this.contextCompactor = DomainPreconditions.requireNonNull(contextCompactor, "contextCompactor");
        this.wsPublisher = wsPublisher == null ? WsEventPublisher.noop() : wsPublisher;
        this.cancellationPort = cancellationPort == null ? RunCancellationPort.noop() : cancellationPort;
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
        this.systemSettingsRepository = systemSettingsRepository;
        this.browserLockPort = browserLockPort;
        this.takeoverRepository = takeoverRepository;
    }

    @Override
    public void markRunStarted(String runId, String assistantId, String userId, String triggerType) {
        UUID uid = UUID.fromString(userId);
        UUID aid = UUID.fromString(assistantId);
        Map<String, Object> runData = new LinkedHashMap<>();
        runData.put("assistantId", assistantId);
        runData.put("runId", runId);
        runData.put("triggerType", triggerType == null ? "user_message" : triggerType);
        wsPublisher.publishToUser(uid, aid, WsEventType.RUN_STARTED, mapper.writeValueAsString(runData));

        publishStatus(uid, aid, "typing", runId);
    }

    @Override
    public StepActivityOutput executeAgentStep(StepActivityInput input) {
        ActivityExecutionContext ctx = Activity.getExecutionContext();
        UUID uid = UUID.fromString(input.userId);
        UUID aid = UUID.fromString(input.assistantId);

        SystemSettings settings = systemSettingsRepository == null
                ? SystemSettings.DEFAULTS
                : systemSettingsRepository.load();
        int maxInputTokens = settings.maxInputTokens() > 0
                ? settings.maxInputTokens()
                : PlatformLimits.DEFAULT_MAX_INPUT_TOKENS;
        int maxOutputTokens = settings.maxOutputTokens() > 0
                ? settings.maxOutputTokens()
                : 8192;
        double compactRatio = settings.compactRatio() > 0 && settings.compactRatio() < 1.0
                ? settings.compactRatio()
                : PlatformLimits.DEFAULT_COMPACT_RATIO;
        int softStepWarn = settings.softStepWarn() > 0
                ? settings.softStepWarn()
                : PlatformLimits.DEFAULT_SOFT_STEP_WARN;
        Optional<Assistant> assistantOpt = assistantRepository.findById(uid, aid);
        if (assistantOpt.isPresent()) {
            JsonNode cfg = parseModelConfig(assistantOpt.get());
            maxInputTokens = intField(cfg, maxInputTokens, "maxInputTokens", "max_input_tokens");
            maxOutputTokens = intField(cfg, maxOutputTokens, "maxOutputTokens", "max_output_tokens");
            compactRatio = doubleField(cfg, compactRatio, "compactRatio", "compact_ratio");
            softStepWarn = intField(cfg, softStepWarn, "softStepWarn", "soft_step_warn");
        }

        AgentStepRequest req = new AgentStepRequest(
                uid,
                aid,
                UUID.fromString(input.rootRunId),
                UUID.fromString(input.runId),
                null,
                input.depth,
                input.agentRole,
                "",
                input.stepNo,
                softStepWarn,
                maxInputTokens,
                compactRatio,
                maxOutputTokens,
                input.steeringMessages == null ? List.of() : input.steeringMessages,
                input.scheduleNotice == null ? "" : input.scheduleNotice,
                input.recentGoal == null ? "" : input.recentGoal,
                input.startingToolCallIndex);

        AgentStepResult result = engine.executeStep(req, () -> ctx.heartbeat(input.stepNo));
        StepActivityOutput out = new StepActivityOutput(
                result.outcome().name(),
                result.stepNo(),
                result.epoch(),
                result.toolCallsExecuted(),
                result.errorCode(),
                result.errorMessage());

        for (AgentStepResult.PendingToolCallApproval pending : result.pendingApprovals()) {
            StepActivityOutput.PendingApprovalPayload p = new StepActivityOutput.PendingApprovalPayload();
            p.providerCallId = pending.providerCallId();
            p.approvalId = pending.approval().approvalId().toString();
            p.toolCallId = pending.approval().toolCallId().toString();
            p.toolName = pending.approval().toolName();
            p.argumentsJson = pending.approval().argumentsJson();
            p.argumentsSha256 = pending.approval().argumentsSha256();
            p.expiresAtEpochMs = pending.approval().expiresAt().toEpochMilli();
            out.pendingApprovals.add(p);
        }

        if (result.pendingSubAgentSpawn() != null) {
            AgentStepResult.PendingSubAgentSpawn spawn = result.pendingSubAgentSpawn();
            StepActivityOutput.PendingSubAgentPayload sp = new StepActivityOutput.PendingSubAgentPayload();
            sp.providerCallId = spawn.providerCallId();
            sp.toolCallId = spawn.toolCallId().toString();
            sp.mode = spawn.plan().mode().wireValue();
            for (SubAgentTaskSpec task : spawn.plan().tasks()) {
                StepActivityOutput.SubAgentTaskPayload tp = new StepActivityOutput.SubAgentTaskPayload();
                tp.taskId = task.taskId();
                tp.goal = task.goal();
                tp.systemPrompt = task.systemPrompt();
                tp.allowedTools = new ArrayList<>(task.allowedTools());
                tp.maxSteps = task.maxSteps();
                sp.tasks.add(tp);
            }
            out.pendingSubAgentSpawn = sp;
        }
        return out;
    }

    @Override
    public void resolveApprovalOutcome(ApprovalResolutionInput input) {
        UUID uid = UUID.fromString(input.userId);
        UUID aid = UUID.fromString(input.assistantId);
        UUID rootId = UUID.fromString(input.rootRunId);
        UUID rid = UUID.fromString(input.runId);

        if ("browser_request_takeover".equals(input.toolName)) {
            if (browserLockPort != null) {
                browserLockPort.clearTakeoverLock(aid);
            }
            boolean completed = "completed".equalsIgnoreCase(input.decision)
                    || "approved".equalsIgnoreCase(input.decision);
            boolean expired = "expired".equalsIgnoreCase(input.decision);
            if (expired && takeoverRepository != null && input.approvalId != null && !input.approvalId.isBlank()) {
                try {
                    takeoverRepository.resolve(uid, UUID.fromString(input.approvalId),
                            BrowserTakeoverStatus.EXPIRED, "Timed out waiting for user", java.time.Instant.now());
                } catch (RuntimeException ignored) {
                    // best effort
                }
            }
            String note = (input.comment == null || input.comment.isBlank()) ? "" : input.comment.trim();
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("status", completed ? "completed" : (expired ? "expired" : "cancelled"));
            if (!note.isBlank()) {
                out.put("note", note);
            }
            out.put("message", completed
                    ? "User completed manual browser takeover and handed control back. Call browser_snapshot to inspect the updated page before continuing."
                    : (expired
                        ? "Manual browser takeover timed out without user confirmation."
                        : "User cancelled manual browser takeover."));
            engine.appendToolCallOutput(uid, aid, rid, input.epoch, input.stepNo,
                    input.providerCallId, mapper.writeValueAsString(out));
            return;
        }

        if ("approved".equalsIgnoreCase(input.decision)) {
            engine.executeApprovedTool(
                    uid, aid, rootId, rid, input.epoch, input.stepNo,
                    UUID.fromString(input.approvalId),
                    input.toolCallId == null || input.toolCallId.isBlank()
                            ? UuidV7.next()
                            : UUID.fromString(input.toolCallId),
                    input.providerCallId,
                    input.toolName,
                    input.argumentsJson,
                    input.recentGoal == null ? "" : input.recentGoal,
                    input.callIndex);
        } else {
            String note = (input.comment == null || input.comment.isBlank()) ? "" : " (" + input.comment + ")";
            String msg = "expired".equalsIgnoreCase(input.decision)
                    ? "Tool approval for '" + input.toolName + "' expired without user confirmation."
                    : "User rejected tool call '" + input.toolName + "'" + note + ".";
            engine.appendToolCallOutput(uid, aid, rid, input.epoch, input.stepNo, input.providerCallId, msg);
        }
    }

    @Override
    public SubAgentOutput executeSubAgent(SubAgentInput input) {
        ActivityExecutionContext ctx = Activity.getExecutionContext();
        UUID uid = UUID.fromString(input.userId);
        UUID aid = UUID.fromString(input.assistantId);
        UUID rootId = UUID.fromString(input.rootRunId);
        UUID parentId = UUID.fromString(input.parentRunId);
        UUID subRunId = UuidV7.next();

        String childWorkflowId = (ctx != null && ctx.getInfo() != null && ctx.getInfo().getWorkflowId() != null)
                ? ctx.getInfo().getWorkflowId()
                : "subagent:" + rootId + ":" + subRunId;

        agentRunRepository.create(new NewAgentRun(
                subRunId, uid, aid, rootId, parentId, 1, "subagent", childWorkflowId, TriggerType.USER_MESSAGE));

        Map<String, Object> startData = new LinkedHashMap<>();
        startData.put("rootRunId", rootId.toString());
        startData.put("runId", subRunId.toString());
        startData.put("taskSummary", input.goal == null ? "" : input.goal);
        wsPublisher.publishToUser(uid, aid, WsEventType.SUBAGENT_STARTED, mapper.writeValueAsString(startData));

        Set<String> allowed = input.allowedTools == null ? Set.of() : new LinkedHashSet<>(input.allowedTools);
        AgentLoopEngine.SubAgentExecutionOutcome res;
        try {
            res = engine.executeIsolatedSubAgent(
                    uid, aid, rootId, subRunId, Math.max(1, input.parentEpoch),
                    input.goal, input.systemPrompt, allowed, input.maxSteps,
                    () -> ctx.heartbeat(input.taskId));
        } catch (RuntimeException ex) {
            agentRunRepository.finish(subRunId, AgentRunStatus.FAILED,
                    mapper.writeValueAsString(Map.of("code", "SUBAGENT_ERROR", "message", ex.getMessage())));
            publishSubAgentCompleted(uid, aid, rootId, subRunId, "failed", ex.getMessage());
            return new SubAgentOutput(input.taskId, subRunId.toString(), false, "", ex.getMessage(), 0, null, null);
        }

        AgentRunStatus terminal = res.completed() ? AgentRunStatus.COMPLETED : AgentRunStatus.FAILED;
        agentRunRepository.finish(
                subRunId,
                terminal,
                res.error() == null || res.error().isBlank()
                        ? null
                        : mapper.writeValueAsString(Map.of("code", "SUBAGENT_BLOCKED", "message", res.error())));
        publishSubAgentCompleted(uid, aid, rootId, subRunId, terminal.wireValue(),
                res.completed() ? res.summary() : res.error());

        return new SubAgentOutput(
                input.taskId,
                subRunId.toString(),
                res.completed(),
                res.summary(),
                res.error(),
                res.stepsExecuted(),
                res.requestedPermissionTool(),
                res.requestedPermissionReason());
    }

    @Override
    public void recordSubAgentResults(
            String userId,
            String assistantId,
            String runId,
            int epoch,
            int stepNo,
            String providerCallId,
            List<SubAgentOutput> outputs) {
        UUID uid = UUID.fromString(userId);
        UUID aid = UUID.fromString(assistantId);
        UUID rid = UUID.fromString(runId);

        List<Map<String, Object>> results = new ArrayList<>();
        if (outputs != null) {
            for (SubAgentOutput o : outputs) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("taskId", o.taskId);
                item.put("subRunId", o.subRunId);
                item.put("completed", o.completed);
                item.put("summary", o.summary == null ? "" : o.summary);
                if (o.error != null && !o.error.isBlank()) {
                    item.put("error", o.error);
                }
                if (o.requestedPermissionTool != null && !o.requestedPermissionTool.isBlank()) {
                    item.put("requestedPermissionTool", o.requestedPermissionTool);
                    item.put("requestedPermissionReason", o.requestedPermissionReason);
                }
                results.add(item);
            }
        }
        String payload = mapper.writeValueAsString(Map.of("subAgentResults", results));
        engine.appendToolCallOutput(uid, aid, rid, epoch, stepNo, providerCallId, payload);
    }

    private void publishSubAgentCompleted(
            UUID userId, UUID assistantId, UUID rootRunId, UUID subRunId, String status, String summary) {
        Map<String, Object> doneData = new LinkedHashMap<>();
        doneData.put("rootRunId", rootRunId.toString());
        doneData.put("runId", subRunId.toString());
        doneData.put("status", status);
        doneData.put("summary", summary == null ? "" : summary);
        wsPublisher.publishToUser(userId, assistantId, WsEventType.SUBAGENT_COMPLETED,
                mapper.writeValueAsString(doneData));
    }

    @Override
    public void finishRun(
            String runId,
            String assistantId,
            String userId,
            String status,
            String errorCode,
            String errorMessage) {
        UUID rid = UUID.fromString(runId);
        UUID uid = UUID.fromString(userId);
        UUID aid = UUID.fromString(assistantId);
        AgentRunStatus terminalStatus = AgentRunStatus.fromWire(status);

        String errorJson = null;
        if (errorCode != null && !errorCode.isBlank()) {
            Map<String, Object> err = new LinkedHashMap<>();
            err.put("code", errorCode);
            err.put("message", errorMessage == null ? "" : errorMessage);
            errorJson = mapper.writeValueAsString(err);
        }

        Optional<AgentRun> finished = agentRunRepository.finish(rid, terminalStatus, errorJson);
        cancellationPort.clear(rid);

        TokenUsage usage = finished.map(AgentRun::usage).orElse(TokenUsage.ZERO);
        Map<String, Object> usageMap = new LinkedHashMap<>();
        usageMap.put("inputTokens", usage.inputTokens());
        usageMap.put("cachedTokens", usage.cachedTokens());
        usageMap.put("outputTokens", usage.outputTokens());
        usageMap.put("reasoningTokens", usage.reasoningTokens());

        Map<String, Object> runPayload = new LinkedHashMap<>();
        runPayload.put("assistantId", assistantId);
        runPayload.put("runId", runId);
        runPayload.put("status", terminalStatus.wireValue());
        runPayload.put("usage", usageMap);
        if (errorCode != null && !errorCode.isBlank()) {
            runPayload.put("error", Map.of("code", errorCode, "message", errorMessage == null ? "" : errorMessage));
        }
        WsEventType terminalEvent = switch (terminalStatus) {
            case FAILED -> WsEventType.RUN_FAILED;
            case CANCELLED -> WsEventType.RUN_CANCELLED;
            case FORCE_STOPPED -> WsEventType.RUN_FORCE_STOPPED;
            default -> WsEventType.RUN_COMPLETED;
        };
        wsPublisher.publishToUser(uid, aid, terminalEvent, mapper.writeValueAsString(runPayload));
        publishStatus(uid, aid, "idle", runId);
    }

    @Override
    public void runManualCompact(String userId, String assistantId) {
        UUID uid = UUID.fromString(userId);
        UUID aid = UUID.fromString(assistantId);
        Optional<Assistant> assistantOpt = assistantRepository.findById(uid, aid);
        if (assistantOpt.isEmpty()) {
            return;
        }
        Assistant assistant = assistantOpt.get();
        SystemSettings settings = systemSettingsRepository == null
                ? SystemSettings.DEFAULTS
                : systemSettingsRepository.load();
        int defaultMaxInput = settings.maxInputTokens() > 0
                ? settings.maxInputTokens()
                : PlatformLimits.DEFAULT_MAX_INPUT_TOKENS;
        double defaultCompactRatio = settings.compactRatio() > 0 && settings.compactRatio() < 1.0
                ? settings.compactRatio()
                : PlatformLimits.DEFAULT_COMPACT_RATIO;
        JsonNode cfg = parseModelConfig(assistant);
        int maxInputTokens = intField(cfg, defaultMaxInput, "maxInputTokens", "max_input_tokens");
        double compactRatio = doubleField(cfg, defaultCompactRatio, "compactRatio", "compact_ratio");

        publishStatus(uid, aid, "compacting", null);
        try {
            AssembledContext assembled = contextAssembler.assemble(uid, aid, assistant.currentEpoch());
            Optional<CompactionResult> compacted = contextCompactor.compactIfNeeded(
                    assistant,
                    assembled,
                    null,
                    0,
                    maxInputTokens,
                    compactRatio,
                    true);
            if (compacted.isPresent()) {
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("assistantId", assistantId);
                payload.put("status", "idle");
                payload.put("currentEpoch", compacted.get().newEpoch());
                wsPublisher.publishToUser(uid, aid, WsEventType.ASSISTANT_STATUS, mapper.writeValueAsString(payload));
                return;
            }
        } finally {
            publishStatus(uid, aid, "idle", null);
        }
    }

    private void publishStatus(UUID userId, UUID assistantId, String status, String runId) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("assistantId", assistantId.toString());
        payload.put("status", status);
        if (runId != null) {
            payload.put("runId", runId);
        }
        wsPublisher.publishToUser(userId, assistantId, WsEventType.ASSISTANT_STATUS, mapper.writeValueAsString(payload));
    }

    private JsonNode parseModelConfig(Assistant assistant) {
        if (assistant.modelConfig() == null || assistant.modelConfig().raw().isBlank()) {
            return mapper.createObjectNode();
        }
        try {
            return mapper.readTree(assistant.modelConfig().raw());
        } catch (RuntimeException ex) {
            return mapper.createObjectNode();
        }
    }

    private static int intField(JsonNode node, int fallback, String... keys) {
        for (String key : keys) {
            JsonNode child = node.get(key);
            if (child != null && child.isNumber() && child.asInt() > 0) {
                return child.asInt();
            }
        }
        return fallback;
    }

    private static double doubleField(JsonNode node, double fallback, String... keys) {
        for (String key : keys) {
            JsonNode child = node.get(key);
            if (child != null && child.isNumber() && child.asDouble() > 0.0) {
                return child.asDouble();
            }
        }
        return fallback;
    }
}
