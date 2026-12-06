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
import app.maltese.yuki.domain.agent.RunEventPublisher;
import app.maltese.yuki.domain.agent.RunEventType;
import app.maltese.yuki.domain.conversation.Conversation;
import app.maltese.yuki.domain.conversation.ConversationRepository;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.PlatformLimits;
import app.maltese.yuki.domain.shared.TokenUsage;
import io.temporal.activity.Activity;
import io.temporal.activity.ActivityExecutionContext;
import tools.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public final class ConversationLoopActivitiesImpl implements ConversationLoopActivities {

    private final AgentLoopEngine engine;
    private final AgentRunRepository agentRunRepository;
    private final ConversationRepository conversationRepository;
    private final ContextAssembler contextAssembler;
    private final ContextCompactor contextCompactor;
    private final RunEventPublisher eventPublisher;
    private final RunCancellationPort cancellationPort;
    private final ObjectMapper mapper;

    public ConversationLoopActivitiesImpl(
            AgentLoopEngine engine,
            AgentRunRepository agentRunRepository,
            ConversationRepository conversationRepository,
            ContextAssembler contextAssembler,
            ContextCompactor contextCompactor,
            RunEventPublisher eventPublisher,
            RunCancellationPort cancellationPort,
            ObjectMapper mapper) {
        this.engine = DomainPreconditions.requireNonNull(engine, "engine");
        this.agentRunRepository = DomainPreconditions.requireNonNull(agentRunRepository, "agentRunRepository");
        this.conversationRepository = DomainPreconditions.requireNonNull(conversationRepository, "conversationRepository");
        this.contextAssembler = DomainPreconditions.requireNonNull(contextAssembler, "contextAssembler");
        this.contextCompactor = DomainPreconditions.requireNonNull(contextCompactor, "contextCompactor");
        this.eventPublisher = eventPublisher == null ? RunEventPublisher.noop() : eventPublisher;
        this.cancellationPort = cancellationPort == null ? RunCancellationPort.noop() : cancellationPort;
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
    }

    @Override
    public void markRunStarted(String runId, String conversationId, String userId, String triggerType) {
        UUID rid = UUID.fromString(runId);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("root_run_id", runId);
        data.put("run_id", runId);
        data.put("conversation_id", conversationId);
        data.put("trigger_type", triggerType == null ? "user_message" : triggerType);
        eventPublisher.publishRunEvent(rid, RunEventType.RUN_STARTED, mapper.writeValueAsString(data));

        publishConversationRunning(UUID.fromString(userId), UUID.fromString(conversationId), true);
    }

    @Override
    public StepActivityOutput executeAgentStep(StepActivityInput input) {
        ActivityExecutionContext ctx = Activity.getExecutionContext();
        AgentStepRequest req = new AgentStepRequest(
                UUID.fromString(input.userId),
                UUID.fromString(input.conversationId),
                UUID.fromString(input.rootRunId),
                UUID.fromString(input.runId),
                null,
                input.agentRole,
                "",
                input.stepNo,
                PlatformLimits.DEFAULT_SOFT_STEP_WARN,
                PlatformLimits.DEFAULT_MAX_INPUT_TOKENS,
                PlatformLimits.DEFAULT_COMPACT_RATIO,
                8192,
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
            String conversationId,
            String userId,
            String status,
            String errorCode,
            String errorMessage) {
        UUID rid = UUID.fromString(runId);
        UUID uid = UUID.fromString(userId);
        UUID cid = UUID.fromString(conversationId);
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
        usageMap.put("input_tokens", usage.inputTokens());
        usageMap.put("cached_tokens", usage.cachedTokens());
        usageMap.put("output_tokens", usage.outputTokens());
        usageMap.put("reasoning_tokens", usage.reasoningTokens());

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("run_id", runId);
        data.put("status", terminalStatus.wireValue());
        data.put("usage", usageMap);
        data.put("error", errorCode == null ? null : Map.of("code", errorCode, "message", errorMessage == null ? "" : errorMessage));
        eventPublisher.publishRunEvent(rid, RunEventType.RUN_COMPLETED, mapper.writeValueAsString(data));

        publishConversationRunning(uid, cid, false);
    }

    @Override
    public void runManualCompact(String userId, String conversationId) {
        UUID uid = UUID.fromString(userId);
        UUID cid = UUID.fromString(conversationId);
        Optional<Conversation> convOpt = conversationRepository.findById(uid, cid);
        if (convOpt.isEmpty()) {
            return;
        }
        Conversation conv = convOpt.get();
        AssembledContext assembled = contextAssembler.assemble(uid, cid, conv.currentEpoch());
        Optional<CompactionResult> compacted = contextCompactor.compactIfNeeded(
                conv,
                assembled,
                null,
                0,
                PlatformLimits.DEFAULT_MAX_INPUT_TOKENS,
                PlatformLimits.DEFAULT_COMPACT_RATIO,
                true);
        if (compacted.isPresent()) {
            publishConversationRunning(uid, cid, false);
        }
    }

    private void publishConversationRunning(UUID userId, UUID conversationId, boolean running) {
        conversationRepository.findById(userId, conversationId).ifPresent(conv -> {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("conversation_id", conv.id().toString());
            payload.put("title", conv.title());
            payload.put("folder_id", conv.folderId() == null ? null : conv.folderId().toString());
            payload.put("last_seq", conv.lastSeq());
            payload.put("running", running);
            eventPublisher.publishUserEvent(userId, RunEventType.CONVERSATION_UPDATED, mapper.writeValueAsString(payload));
        });
    }
}
