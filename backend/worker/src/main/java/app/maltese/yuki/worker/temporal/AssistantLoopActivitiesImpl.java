package app.maltese.yuki.worker.temporal;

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
import app.maltese.yuki.domain.agent.RunCancellationPort;
import app.maltese.yuki.domain.agent.WsEventPublisher;
import app.maltese.yuki.domain.agent.WsEventType;
import app.maltese.yuki.domain.assistant.Assistant;
import app.maltese.yuki.domain.assistant.AssistantRepository;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.PlatformLimits;
import app.maltese.yuki.domain.shared.TokenUsage;
import io.temporal.activity.Activity;
import io.temporal.activity.ActivityExecutionContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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

    public AssistantLoopActivitiesImpl(
            AgentLoopEngine engine,
            AgentRunRepository agentRunRepository,
            AssistantRepository assistantRepository,
            ContextAssembler contextAssembler,
            ContextCompactor contextCompactor,
            WsEventPublisher wsPublisher,
            RunCancellationPort cancellationPort,
            ObjectMapper mapper) {
        this.engine = DomainPreconditions.requireNonNull(engine, "engine");
        this.agentRunRepository = DomainPreconditions.requireNonNull(agentRunRepository, "agentRunRepository");
        this.assistantRepository = DomainPreconditions.requireNonNull(assistantRepository, "assistantRepository");
        this.contextAssembler = DomainPreconditions.requireNonNull(contextAssembler, "contextAssembler");
        this.contextCompactor = DomainPreconditions.requireNonNull(contextCompactor, "contextCompactor");
        this.wsPublisher = wsPublisher == null ? WsEventPublisher.noop() : wsPublisher;
        this.cancellationPort = cancellationPort == null ? RunCancellationPort.noop() : cancellationPort;
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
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

        int maxInputTokens = PlatformLimits.DEFAULT_MAX_INPUT_TOKENS;
        int maxOutputTokens = 8192;
        double compactRatio = PlatformLimits.DEFAULT_COMPACT_RATIO;
        int softStepWarn = PlatformLimits.DEFAULT_SOFT_STEP_WARN;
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
        return new StepActivityOutput(
                result.outcome().name(),
                result.stepNo(),
                result.epoch(),
                result.toolCallsExecuted(),
                result.errorCode(),
                result.errorMessage());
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
        JsonNode cfg = parseModelConfig(assistant);
        int maxInputTokens = intField(cfg, PlatformLimits.DEFAULT_MAX_INPUT_TOKENS, "maxInputTokens", "max_input_tokens");
        double compactRatio = doubleField(cfg, PlatformLimits.DEFAULT_COMPACT_RATIO, "compactRatio", "compact_ratio");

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
