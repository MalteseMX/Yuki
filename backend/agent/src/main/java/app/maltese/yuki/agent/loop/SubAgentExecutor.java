package app.maltese.yuki.agent.loop;

import app.maltese.yuki.common.id.UuidV7;
import app.maltese.yuki.domain.agent.AgentRunRepository;
import app.maltese.yuki.domain.agent.RunCancellationPort;
import app.maltese.yuki.domain.agent.WsEventPublisher;
import app.maltese.yuki.domain.agent.WsEventType;
import app.maltese.yuki.domain.assistant.Assistant;
import app.maltese.yuki.domain.assistant.AssistantRepository;
import app.maltese.yuki.domain.llm.LlmClient;
import app.maltese.yuki.domain.llm.LlmContentPart;
import app.maltese.yuki.domain.llm.LlmInputItem;
import app.maltese.yuki.domain.llm.LlmRequest;
import app.maltese.yuki.domain.llm.LlmResponse;
import app.maltese.yuki.domain.llm.LlmStreamListener;
import app.maltese.yuki.domain.settings.SystemSettings;
import app.maltese.yuki.domain.settings.SystemSettingsRepository;
import app.maltese.yuki.domain.shared.RawJson;
import app.maltese.yuki.domain.shared.ReasoningEffort;
import app.maltese.yuki.domain.tool.SubAgentToolPolicy;
import app.maltese.yuki.domain.tool.ToolDispatcher;
import app.maltese.yuki.domain.tool.ToolExecContext;
import app.maltese.yuki.domain.tool.ToolResult;
import app.maltese.yuki.domain.tool.ToolSpec;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.stream.Collectors;

/**
 * Runs an isolated depth=1 sub-agent cognitive loop in ephemeral memory so scratchpad turns never
 * pollute the parent assistant's L0 context window or chat timeline, while billing/runs attribute
 * to {@code rootRunId}.
 */
final class SubAgentExecutor {

    private static final String DEFAULT_SUBAGENT_INSTRUCTIONS =
            "You are a focused temporary sub-agent working for the main assistant. "
                    + "Complete the assigned subtask using only your allowed tools and return a concise factual summary. "
                    + "Never attempt to message the user directly or modify core memory.";

    private final AssistantRepository assistantRepository;
    private final AgentRunRepository agentRunRepository;
    private final LlmClient llmClient;
    private final ToolDispatcher toolDispatcher;
    private final SystemSettingsRepository systemSettingsRepository;
    private final WsEventPublisher wsPublisher;
    private final RunCancellationPort cancellationPort;
    private final ObjectMapper mapper;
    private final BiFunction<Assistant, SystemSettings, String> modelResolver;
    private final BiFunction<RawJson, SystemSettings, ReasoningEffort> effortResolver;

    SubAgentExecutor(
            AssistantRepository assistantRepository,
            AgentRunRepository agentRunRepository,
            LlmClient llmClient,
            ToolDispatcher toolDispatcher,
            SystemSettingsRepository systemSettingsRepository,
            WsEventPublisher wsPublisher,
            RunCancellationPort cancellationPort,
            ObjectMapper mapper,
            BiFunction<Assistant, SystemSettings, String> modelResolver,
            BiFunction<RawJson, SystemSettings, ReasoningEffort> effortResolver) {
        this.assistantRepository = assistantRepository;
        this.agentRunRepository = agentRunRepository;
        this.llmClient = llmClient;
        this.toolDispatcher = toolDispatcher;
        this.systemSettingsRepository = systemSettingsRepository;
        this.wsPublisher = wsPublisher;
        this.cancellationPort = cancellationPort;
        this.mapper = mapper;
        this.modelResolver = modelResolver;
        this.effortResolver = effortResolver;
    }

    AgentLoopEngine.SubAgentExecutionOutcome execute(
            UUID userId,
            UUID assistantId,
            UUID rootRunId,
            UUID subRunId,
            int parentEpoch,
            String goal,
            String subSystemPrompt,
            Set<String> allowedTools,
            int maxSteps,
            Runnable heartbeat) {
        Runnable safeHeartbeat = heartbeat == null ? () -> {
        } : heartbeat;
        Assistant assistant = assistantRepository.findById(userId, assistantId)
                .orElseThrow(() -> new IllegalStateException("assistant not found: " + assistantId));
        int boundedSteps = Math.max(1, Math.min(15, maxSteps <= 0 ? 6 : maxSteps));

        List<ToolSpec> availableTools = toolDispatcher.listAvailableTools(userId, "subagent").stream()
                .filter(t -> !SubAgentToolPolicy.isForbidden(t.name()))
                .filter(t -> allowedTools == null || allowedTools.isEmpty() || allowedTools.contains(t.name()))
                .toList();
        Set<String> effectiveAllowlist = availableTools.stream()
                .map(ToolSpec::name)
                .collect(Collectors.toUnmodifiableSet());

        String instructions = (subSystemPrompt == null || subSystemPrompt.isBlank())
                ? DEFAULT_SUBAGENT_INSTRUCTIONS
                : subSystemPrompt;

        List<LlmInputItem> history = new ArrayList<>();
        history.add(LlmInputItem.userText("Sub-agent task goal:\n" + goal));

        int totalToolCalls = 0;
        String lastText = "";
        for (int step = 1; step <= boundedSteps; step++) {
            safeHeartbeat.run();
            if (cancellationPort.isCancelled(subRunId) || cancellationPort.isCancelled(rootRunId)) {
                return new AgentLoopEngine.SubAgentExecutionOutcome(
                        false, "", "Cancelled by parent run", step - 1, null, null);
            }

            SystemSettings settings = systemSettingsRepository == null ? null : systemSettingsRepository.load();
            LlmRequest llmReq = new LlmRequest(
                    modelResolver.apply(assistant, settings),
                    instructions,
                    List.copyOf(history),
                    availableTools,
                    4096,
                    effortResolver.apply(assistant.modelConfig(), settings),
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
            LlmResponse resp = llmClient.streamResponse(llmReq, throttledHeartbeatListener(safeHeartbeat));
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
                return new AgentLoopEngine.SubAgentExecutionOutcome(true, lastText, "", step, null, null);
            }

            for (LlmInputItem call : calls) {
                safeHeartbeat.run();
                if (cancellationPort.isCancelled(subRunId) || cancellationPort.isCancelled(rootRunId)) {
                    return new AgentLoopEngine.SubAgentExecutionOutcome(
                            false, "", "Cancelled by parent run", step, null, null);
                }
                if (SubAgentToolPolicy.isForbidden(call.name())
                        || (!effectiveAllowlist.isEmpty() && !effectiveAllowlist.contains(call.name()))) {
                    String reason = "Sub-agent attempted tool outside granted scope: " + call.name();
                    publishPermissionRequested(userId, assistantId, rootRunId, subRunId, call.name(), reason);
                    return new AgentLoopEngine.SubAgentExecutionOutcome(
                            false, lastText, reason, step, call.name(), reason);
                }
                ToolExecContext ctx = new ToolExecContext(
                        userId, assistantId, rootRunId, subRunId, 1, parentEpoch, step,
                        UuidV7.next(), "subagent", goal, effectiveAllowlist, null);
                ToolResult tr = toolDispatcher.execute(ctx, call.name(), call.arguments(), totalToolCalls++);
                history.add(LlmInputItem.functionCallOutput(call.callId(), tr.output()));
            }
        }
        return new AgentLoopEngine.SubAgentExecutionOutcome(
                true,
                lastText.isBlank() ? "Sub-agent reached step budget (" + boundedSteps + ") without final text." : lastText,
                "",
                boundedSteps,
                null,
                null);
    }

    private static LlmStreamListener throttledHeartbeatListener(Runnable safeHeartbeat) {
        return new LlmStreamListener() {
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
    }

    private void publishPermissionRequested(
            UUID userId, UUID assistantId, UUID rootRunId, UUID subRunId, String toolName, String reason) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("rootRunId", rootRunId.toString());
        data.put("runId", subRunId.toString());
        data.put("toolName", toolName);
        data.put("reason", reason);
        wsPublisher.publishToUser(userId, assistantId, WsEventType.SUBAGENT_PERMISSION_REQUESTED,
                mapper.writeValueAsString(data));
    }
}
