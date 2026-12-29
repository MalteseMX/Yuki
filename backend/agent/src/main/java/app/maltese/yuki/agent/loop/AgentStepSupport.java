package app.maltese.yuki.agent.loop;

import app.maltese.yuki.agent.context.AssembledContext;
import app.maltese.yuki.agent.context.ReminderOutput;
import app.maltese.yuki.domain.account.UserAccount;
import app.maltese.yuki.domain.agent.WsEventPublisher;
import app.maltese.yuki.domain.agent.WsEventType;
import app.maltese.yuki.domain.assistant.Assistant;
import app.maltese.yuki.domain.assistant.AssistantMessage;
import app.maltese.yuki.domain.assistant.AssistantStatus;
import app.maltese.yuki.domain.billing.InsufficientCreditsException;
import app.maltese.yuki.domain.catalog.ModelCatalogRepository;
import app.maltese.yuki.domain.catalog.ProviderModel;
import app.maltese.yuki.domain.llm.LlmInputItem;
import app.maltese.yuki.domain.settings.SystemSettings;
import app.maltese.yuki.domain.shared.RawJson;
import app.maltese.yuki.domain.shared.ReasoningEffort;
import app.maltese.yuki.domain.tool.ToolResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Configuration resolution and real-time WebSocket event publication helpers
 * extracted from {@link AgentLoopEngine}.
 */
final class AgentStepSupport {

    private static final Logger log = LoggerFactory.getLogger(AgentStepSupport.class);

    private final ModelCatalogRepository modelCatalogRepository;
    private final WsEventPublisher wsPublisher;
    private final ObjectMapper mapper;
    private final String defaultInstructions;
    private final String memoryGuidelines;

    AgentStepSupport(
            ModelCatalogRepository modelCatalogRepository,
            WsEventPublisher wsPublisher,
            ObjectMapper mapper,
            String defaultInstructions,
            String memoryGuidelines) {
        this.modelCatalogRepository = modelCatalogRepository;
        this.wsPublisher = wsPublisher;
        this.mapper = mapper;
        this.defaultInstructions = defaultInstructions;
        this.memoryGuidelines = memoryGuidelines == null ? "" : memoryGuidelines.trim();
    }

    String resolveInstructions(AgentStepRequest req, Assistant assistant) {
        if (!req.instructions().isBlank()) {
            return req.instructions();
        }
        if (!assistant.systemPrompt().isBlank()) {
            String custom = assistant.systemPrompt().trim();
            if (req.depth() == 0 && !memoryGuidelines.isBlank() && !custom.contains("memory_graph_upsert")) {
                return custom + "\n\n" + memoryGuidelines;
            }
            return custom;
        }
        return defaultInstructions;
    }

    String extractUserTimezone(UserAccount user) {
        if (user == null || user.settingsJson() == null) {
            return "Asia/Shanghai";
        }
        try {
            JsonNode node = mapper.readTree(user.settingsJson().raw());
            JsonNode tz = node.get("timezone");
            if (tz != null && !tz.isNull() && !tz.asString().isBlank()) {
                return tz.asString().trim();
            }
        } catch (RuntimeException ex) {
            log.debug("Failed to parse user timezone from settingsJson: {}", ex.getMessage());
        }
        return "Asia/Shanghai";
    }

    String resolveChatModel(Assistant assistant, SystemSettings settings) {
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

    ReasoningEffort resolveReasoningEffort(RawJson modelConfig, SystemSettings settings) {
        if (modelConfig != null) {
            try {
                JsonNode node = mapper.readTree(modelConfig.raw());
                JsonNode eff = node.get("reasoningEffort");
                if (eff == null || eff.isNull()) {
                    eff = node.get("reasoning_effort");
                }
                if (eff != null && !eff.isNull() && !eff.asString().isBlank()) {
                    return ReasoningEffort.parseOrDefault(eff.asString(), ReasoningEffort.MEDIUM);
                }
            } catch (RuntimeException ex) {
                log.debug("Failed to parse reasoningEffort from modelConfig: {}", ex.getMessage());
            }
        }
        if (settings != null && settings.defaultReasoningEffort() != null && !settings.defaultReasoningEffort().isBlank()) {
            return ReasoningEffort.parseOrDefault(settings.defaultReasoningEffort(), ReasoningEffort.MEDIUM);
        }
        return ReasoningEffort.MEDIUM;
    }

    static long findLatestInjectedCoreRev(AssembledContext assembled) {
        long rev = assembled.checkpoint() == null ? 0L : assembled.checkpoint().baselineCoreRev();
        for (var item : assembled.persistedItems()) {
            if (item.coreRevInjected() != null && item.coreRevInjected() > rev) {
                rev = item.coreRevInjected();
            }
        }
        return rev;
    }

    static boolean shouldPersistReminder(AgentStepRequest req, ReminderOutput reminder) {
        return reminder.injectedCoreRev() != null
                || !req.steeringMessages().isEmpty()
                || !req.scheduleNotice().isBlank()
                || reminder.softStepWarningTriggered();
    }

    static boolean isInsufficientCredits(IllegalStateException ex) {
        if (ex instanceof InsufficientCreditsException) {
            return true;
        }
        String msg = ex.getMessage();
        return msg != null && msg.toLowerCase(Locale.ROOT).contains("insufficient");
    }

    void publishStatus(AgentStepRequest req, AssistantStatus status) {
        if (req.depth() > 0) {
            return;
        }
        wsPublisher.publishToUser(
                req.userId(),
                req.assistantId(),
                WsEventType.ASSISTANT_STATUS,
                toJson(Map.of("status", status.wireValue())));
    }

    void publishToolStarted(AgentStepRequest req, UUID toolCallId, LlmInputItem call) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("runId", req.runId().toString());
        data.put("toolCallId", toolCallId.toString());
        data.put("toolName", call.name());
        wsPublisher.publishToUser(req.userId(), req.assistantId(), WsEventType.RUN_TOOL_STARTED, toJson(data));
    }

    void publishToolFinished(
            AgentStepRequest req, UUID toolCallId, LlmInputItem call, ToolResult result, long durationMs) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("runId", req.runId().toString());
        data.put("toolCallId", toolCallId.toString());
        data.put("toolName", call.name());
        data.put("status", result.error() ? "failed" : "succeeded");
        data.put("durationMs", durationMs);
        wsPublisher.publishToUser(req.userId(), req.assistantId(), WsEventType.RUN_TOOL_FINISHED, toJson(data));
    }

    void publishMessageCreated(AgentStepRequest req, AssistantMessage msg, List<Map<String, Object>> parts) {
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

    String toJson(Object obj) {
        return mapper.writeValueAsString(obj);
    }

    private static boolean containsModel(List<ProviderModel> models, String modelId) {
        for (ProviderModel pm : models) {
            if (pm.enabled() && modelId.equals(pm.modelId())) {
                return true;
            }
        }
        return false;
    }
}
