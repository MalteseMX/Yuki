package app.maltese.yuki.api.assistant;

import app.maltese.yuki.common.id.UuidV7;
import app.maltese.yuki.agent.context.ContextItemCodec;
import app.maltese.yuki.api.error.ApiException;
import app.maltese.yuki.api.error.ErrorCode;
import app.maltese.yuki.common.event.EventType;
import app.maltese.yuki.common.event.SchemaVersion;
import app.maltese.yuki.common.kafka.KafkaPartitionKeys;
import app.maltese.yuki.common.kafka.KafkaTopics;
import app.maltese.yuki.common.workflow.WorkflowIds;
import app.maltese.yuki.domain.agent.AgentRun;
import app.maltese.yuki.domain.agent.AgentRunRepository;
import app.maltese.yuki.domain.agent.ContextItemType;
import app.maltese.yuki.domain.agent.ContextRepository;
import app.maltese.yuki.domain.agent.NewAgentRun;
import app.maltese.yuki.domain.agent.NewContextItem;
import app.maltese.yuki.domain.agent.RunCancellationPort;
import app.maltese.yuki.domain.agent.TriggerType;
import app.maltese.yuki.domain.agent.WsEventPublisher;
import app.maltese.yuki.domain.agent.WsEventType;
import app.maltese.yuki.domain.llm.LlmContentPart;
import app.maltese.yuki.domain.llm.LlmInputItem;
import app.maltese.yuki.domain.assistant.Assistant;
import app.maltese.yuki.domain.assistant.AssistantMessage;
import app.maltese.yuki.domain.assistant.AssistantRepository;
import app.maltese.yuki.domain.assistant.AssistantTemplate;
import app.maltese.yuki.domain.assistant.AssistantTemplateRepository;
import app.maltese.yuki.domain.assistant.AssistantUpdate;
import app.maltese.yuki.domain.assistant.MessageRole;
import app.maltese.yuki.domain.assistant.MessageSenderType;
import app.maltese.yuki.domain.assistant.NewAssistant;
import app.maltese.yuki.domain.assistant.NewAssistantMessage;
import app.maltese.yuki.domain.outbox.OutboxEvent;
import app.maltese.yuki.domain.outbox.OutboxRepository;
import app.maltese.yuki.domain.settings.SystemSettings;
import app.maltese.yuki.domain.settings.SystemSettingsRepository;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.RawJson;
import app.maltese.yuki.domain.tool.ToolApproval;
import app.maltese.yuki.domain.tool.ToolApprovalRepository;
import app.maltese.yuki.domain.tool.ToolApprovalStatus;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

public class AssistantService {

    public record AssistantTemplateView(
            UUID id,
            String name,
            String avatarUrl,
            String bio,
            String systemPrompt,
            String defaultModelName,
            JsonNode defaultModelConfig,
            JsonNode defaultToolConfig,
            int sortOrder
    ) {
        static AssistantTemplateView from(AssistantTemplate t, ObjectMapper mapper) {
            return new AssistantTemplateView(
                    t.id(),
                    t.name(),
                    t.avatarUrl(),
                    t.bio(),
                    t.systemPrompt(),
                    t.defaultModelName(),
                    parseRawJson(t.defaultModelConfig(), mapper),
                    parseRawJson(t.defaultToolConfig(), mapper),
                    t.sortOrder());
        }
    }

    public record MessageView(
            UUID id,
            UUID userId,
            UUID assistantId,
            long seq,
            String clientMsgId,
            String role,
            String senderType,
            UUID runId,
            UUID toolCallId,
            String contentText,
            JsonNode parts,
            Long replyToSeq,
            Instant createdAt,
            Instant updatedAt
    ) {
        public static MessageView from(AssistantMessage m, ObjectMapper mapper) {
            return new MessageView(
                    m.id(),
                    m.userId(),
                    m.assistantId(),
                    m.seq(),
                    m.clientMsgId(),
                    m.role().wireValue(),
                    m.senderType().wireValue(),
                    m.runId(),
                    m.toolCallId(),
                    m.contentText(),
                    parseJsonArray(m.partsJson(), mapper),
                    m.replyToSeq(),
                    m.createdAt(),
                    m.updatedAt());
        }
    }

    public record AssistantView(
            UUID id,
            UUID userId,
            String name,
            UUID avatarAssetId,
            String bio,
            String systemPrompt,
            String modelName,
            JsonNode modelConfig,
            JsonNode toolConfig,
            long lastSeq,
            long lastReadSeq,
            int unreadCount,
            int currentEpoch,
            long coreMemoryRev,
            boolean pinned,
            boolean archived,
            Instant lastMessageAt,
            String status,
            MessageView lastMessage,
            Instant createdAt,
            Instant updatedAt
    ) {
        static AssistantView from(Assistant a, MessageView lastMessage, ObjectMapper mapper) {
            return new AssistantView(
                    a.id(),
                    a.userId(),
                    a.name(),
                    a.avatarAssetId(),
                    a.bio(),
                    a.systemPrompt(),
                    a.modelName(),
                    parseRawJson(a.modelConfig(), mapper),
                    parseRawJson(a.toolConfig(), mapper),
                    a.lastSeq(),
                    a.lastReadSeq(),
                    a.unreadCount(),
                    a.currentEpoch(),
                    a.coreMemoryRev(),
                    a.pinned(),
                    a.archived(),
                    a.lastMessageAt(),
                    "idle",
                    lastMessage,
                    a.createdAt(),
                    a.updatedAt());
        }
    }

    public record BootstrapView(Instant serverTime, List<AssistantView> assistants) {
    }

    public record AssistantDeltaView(
            UUID assistantId,
            long lastSeq,
            long lastReadSeq,
            int unreadCount,
            List<MessageView> messages
    ) {
    }

    public record MarkReadView(long lastReadSeq, int unreadCount) {
    }

    public record ToolApprovalView(
            UUID id,
            UUID userId,
            UUID assistantId,
            UUID runId,
            UUID toolCallId,
            String toolName,
            JsonNode arguments,
            String argumentsSha256,
            String riskLevel,
            String userSummary,
            String reason,
            String status,
            String decidedNote,
            Instant decidedAt,
            Instant expiresAt,
            Instant createdAt
    ) {
        static ToolApprovalView from(ToolApproval a, ObjectMapper mapper) {
            JsonNode argsNode;
            try {
                argsNode = mapper.readTree(a.argumentsJson());
            } catch (RuntimeException ex) {
                argsNode = mapper.createObjectNode();
            }
            return new ToolApprovalView(
                    a.id(),
                    a.userId(),
                    a.assistantId(),
                    a.runId(),
                    a.toolCallId(),
                    a.toolName(),
                    argsNode,
                    a.argumentsSha256(),
                    a.riskLevel().wireValue(),
                    a.userSummary(),
                    a.reason(),
                    a.status().wireValue(),
                    a.decidedNote(),
                    a.decidedAt(),
                    a.expiresAt(),
                    a.createdAt());
        }
    }

    private final AssistantRepository assistants;
    private final AssistantTemplateRepository templates;
    private final AgentRunRepository runs;
    private final ContextRepository contexts;
    private final OutboxRepository outbox;
    private final ToolApprovalRepository approvals;
    private final RunCancellationPort cancellationPort;
    private final WsEventPublisher wsPublisher;
    private final ContextItemCodec codec;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final SystemSettingsRepository systemSettings;

    public AssistantService(
            AssistantRepository assistants,
            AssistantTemplateRepository templates,
            AgentRunRepository runs,
            ContextRepository contexts,
            OutboxRepository outbox,
            ToolApprovalRepository approvals,
            RunCancellationPort cancellationPort,
            WsEventPublisher wsPublisher,
            ContextItemCodec codec,
            ObjectMapper mapper,
            Clock clock) {
        this(assistants, templates, runs, contexts, outbox, approvals,
                cancellationPort, wsPublisher, codec, mapper, clock, null);
    }

    public AssistantService(
            AssistantRepository assistants,
            AssistantTemplateRepository templates,
            AgentRunRepository runs,
            ContextRepository contexts,
            OutboxRepository outbox,
            ToolApprovalRepository approvals,
            RunCancellationPort cancellationPort,
            WsEventPublisher wsPublisher,
            ContextItemCodec codec,
            ObjectMapper mapper,
            Clock clock,
            SystemSettingsRepository systemSettings) {
        this.assistants = DomainPreconditions.requireNonNull(assistants, "assistants");
        this.templates = DomainPreconditions.requireNonNull(templates, "templates");
        this.runs = DomainPreconditions.requireNonNull(runs, "runs");
        this.contexts = DomainPreconditions.requireNonNull(contexts, "contexts");
        this.outbox = DomainPreconditions.requireNonNull(outbox, "outbox");
        this.approvals = DomainPreconditions.requireNonNull(approvals, "approvals");
        this.cancellationPort = cancellationPort == null ? RunCancellationPort.noop() : cancellationPort;
        this.wsPublisher = wsPublisher == null ? WsEventPublisher.noop() : wsPublisher;
        this.codec = codec == null ? new ContextItemCodec(mapper) : codec;
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
        this.clock = clock == null ? Clock.systemUTC() : clock;
        this.systemSettings = systemSettings;
    }

    public List<AssistantTemplateView> listTemplates() {
        return templates.listEnabled().stream()
                .map(t -> AssistantTemplateView.from(t, mapper))
                .toList();
    }

    public List<AssistantView> listAssistants(UUID userId, boolean includeArchived) {
        Boolean archivedFilter = includeArchived ? null : Boolean.FALSE;
        return assistants.listByUser(userId, archivedFilter).stream()
                .map(a -> toViewWithLastMessage(userId, a))
                .toList();
    }

    public AssistantView getAssistant(UUID userId, UUID assistantId) {
        Assistant assistant = requireAssistant(userId, assistantId);
        return toViewWithLastMessage(userId, assistant);
    }

    @Transactional
    public AssistantView createAssistant(
            UUID userId,
            UUID templateId,
            String name,
            String bio,
            String systemPrompt,
            String modelName,
            JsonNode modelConfig,
            JsonNode toolConfig,
            Boolean pinned) {
        AssistantTemplate template = templateId == null
                ? null
                : templates.findById(templateId)
                        .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "assistant template not found"));

        String resolvedName = firstNonBlank(name, template == null ? null : template.name(), "Yuki");
        String resolvedBio = firstNonNull(bio, template == null ? "" : template.bio());
        String resolvedPrompt = firstNonNull(systemPrompt, template == null ? "" : template.systemPrompt());
        String resolvedModel = firstNonBlank(modelName, template == null ? null : template.defaultModelName(), "");
        RawJson resolvedModelCfg = modelConfig != null
                ? new RawJson(mapper.writeValueAsString(modelConfig))
                : (template != null ? template.defaultModelConfig() : RawJson.EMPTY_OBJECT);
        RawJson resolvedToolCfg = toolConfig != null
                ? new RawJson(mapper.writeValueAsString(toolConfig))
                : (template != null ? template.defaultToolConfig() : defaultToolConfig());

        Assistant created = assistants.create(new NewAssistant(
                userId, resolvedName, null, resolvedBio, resolvedPrompt,
                resolvedModel, resolvedModelCfg, resolvedToolCfg));
        if (Boolean.TRUE.equals(pinned)) {
            created = assistants.update(userId, created.id(),
                    new AssistantUpdate(null, null, false, null, null, null, null, null, true, null))
                    .orElse(created);
        }
        return AssistantView.from(created, null, mapper);
    }

    @Transactional
    public AssistantView updateAssistant(
            UUID userId,
            UUID assistantId,
            String name,
            String bio,
            String systemPrompt,
            UUID avatarAssetId,
            String modelName,
            JsonNode modelConfig,
            JsonNode toolConfig,
            Boolean pinned,
            Boolean archived) {
        AssistantUpdate patch = new AssistantUpdate(
                name,
                avatarAssetId,
                false,
                bio,
                systemPrompt,
                modelName,
                modelConfig == null ? null : new RawJson(mapper.writeValueAsString(modelConfig)),
                toolConfig == null ? null : new RawJson(mapper.writeValueAsString(toolConfig)),
                pinned,
                archived);
        Assistant updated = assistants.update(userId, assistantId, patch)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "assistant not found"));
        return toViewWithLastMessage(userId, updated);
    }

    @Transactional
    public void deleteAssistant(UUID userId, UUID assistantId) {
        if (!assistants.softDelete(userId, assistantId)) {
            throw new ApiException(ErrorCode.NOT_FOUND, "assistant not found");
        }
        wsPublisher.publishToUser(
                userId,
                assistantId,
                WsEventType.ASSISTANT_DELETED,
                mapper.writeValueAsString(Map.of("assistantId", assistantId.toString())));
    }

    public BootstrapView syncBootstrap(UUID userId) {
        List<AssistantView> items = listAssistants(userId, false);
        return new BootstrapView(clock.instant(), items);
    }

    public List<AssistantDeltaView> syncDelta(UUID userId, String cursorsRaw, int limit) {
        int boundedLimit = Math.max(1, Math.min(200, limit <= 0 ? 100 : limit));
        Map<UUID, Long> cursorMap = parseCursors(cursorsRaw);
        List<Assistant> allAssistants = assistants.listByUser(userId, false);
        List<AssistantDeltaView> deltas = new ArrayList<>();
        for (Assistant assistant : allAssistants) {
            long afterSeq = cursorMap.getOrDefault(assistant.id(), 0L);
            if (!cursorMap.isEmpty() && !cursorMap.containsKey(assistant.id()) && assistant.lastSeq() == 0) {
                continue;
            }
            List<MessageView> msgs = assistants.listMessagesAfterSeq(userId, assistant.id(), afterSeq, boundedLimit)
                    .stream()
                    .map(m -> MessageView.from(m, mapper))
                    .toList();
            if (!msgs.isEmpty() || cursorMap.containsKey(assistant.id())) {
                deltas.add(new AssistantDeltaView(
                        assistant.id(),
                        assistant.lastSeq(),
                        assistant.lastReadSeq(),
                        assistant.unreadCount(),
                        msgs));
            }
        }
        return deltas;
    }

    public List<MessageView> listMessages(UUID userId, UUID assistantId, Long beforeSeq, Long afterSeq, int limit) {
        requireAssistant(userId, assistantId);
        int bounded = Math.max(1, Math.min(200, limit <= 0 ? 50 : limit));
        List<AssistantMessage> list;
        if (afterSeq != null) {
            list = assistants.listMessagesAfterSeq(userId, assistantId, afterSeq, bounded);
        } else {
            long before = beforeSeq == null ? Long.MAX_VALUE : beforeSeq;
            list = assistants.listMessagesBeforeSeq(userId, assistantId, before, bounded);
        }
        return list.stream().map(m -> MessageView.from(m, mapper)).toList();
    }

    @Transactional
    public MessageView sendMessage(
            UUID userId,
            UUID assistantId,
            String clientMsgId,
            String contentText,
            JsonNode partsNode,
            Long replyToSeq) {
        Assistant assistant = requireAssistant(userId, assistantId);
        String text = contentText == null ? "" : contentText.trim();
        RawJson partsJson;
        if (partsNode != null && partsNode.isArray() && !partsNode.isEmpty()) {
            partsJson = new RawJson(mapper.writeValueAsString(partsNode));
        } else if (!text.isEmpty()) {
            partsJson = new RawJson(mapper.writeValueAsString(List.of(Map.of("type", "text", "text", text))));
        } else {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "message contentText or parts is required");
        }

        String normalizedClientMsgId = (clientMsgId == null || clientMsgId.isBlank()) ? null : clientMsgId.trim();
        AssistantMessage saved = assistants.appendMessage(new NewAssistantMessage(
                userId,
                assistantId,
                normalizedClientMsgId,
                MessageRole.USER,
                MessageSenderType.USER,
                null,
                null,
                text,
                partsJson,
                replyToSeq));

        // If clientMsgId was a retry, the previously committed message already has its runId; avoid duplicate dispatch.
        boolean isDuplicate = normalizedClientMsgId != null && saved.runId() != null;
        if (!isDuplicate) {
            UUID runId = UuidV7.next();
            String workflowId = WorkflowIds.assistantLoop(userId, assistantId);
            runs.create(new NewAgentRun(
                    runId, userId, assistantId, runId, null, 0, "main", workflowId, TriggerType.USER_MESSAGE));
            saved = assistants.attachMessageRunId(saved.id(), runId).orElse(saved);

            LlmInputItem userItem = buildUserContextItem(text, partsNode);
            String ctxPayload = codec.encode(userItem);
            int estimatedTokens = Math.max(1, (text.length() + 3) / 4);
            contexts.appendItems(List.of(new NewContextItem(
                    userId,
                    assistantId,
                    runId,
                    assistant.currentEpoch(),
                    0,
                    ContextItemType.USER_MESSAGE,
                    saved.id(),
                    null,
                    ctxPayload,
                    text,
                    estimatedTokens)));

            int coalesceMs = extractCoalesceMs(assistant);
            Map<String, Object> dispatchPayload = new LinkedHashMap<>();
            dispatchPayload.put("userId", userId.toString());
            dispatchPayload.put("assistantId", assistantId.toString());
            dispatchPayload.put("runId", runId.toString());
            dispatchPayload.put("messageId", saved.id().toString());
            dispatchPayload.put("contentText", text);
            dispatchPayload.put("triggerType", TriggerType.USER_MESSAGE.wireValue());
            dispatchPayload.put("coalesceMs", coalesceMs);

            outbox.publish(new OutboxEvent(
                    UuidV7.next(),
                    KafkaTopics.AGGREGATE_ASSISTANT_DISPATCH,
                    assistantId.toString(),
                    KafkaPartitionKeys.forAssistant(assistantId),
                    EventType.ASSISTANT_MESSAGE_CREATED,
                    SchemaVersion.V1,
                    userId,
                    "",
                    mapper.writeValueAsString(dispatchPayload)));

            MessageView view = MessageView.from(saved, mapper);
            wsPublisher.publishToUser(
                    userId,
                    assistantId,
                    WsEventType.MESSAGE_CREATED,
                    mapper.writeValueAsString(view));
            return view;
        }
        return MessageView.from(saved, mapper);
    }

    @Transactional
    public MarkReadView markRead(UUID userId, UUID assistantId, long lastReadSeq) {
        Assistant updated = assistants.markRead(userId, assistantId, lastReadSeq)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "assistant not found"));
        Map<String, Object> wsPayload = new LinkedHashMap<>();
        wsPayload.put("assistantId", assistantId.toString());
        wsPayload.put("lastReadSeq", updated.lastReadSeq());
        wsPayload.put("unreadCount", updated.unreadCount());
        wsPublisher.publishToUser(
                userId,
                assistantId,
                WsEventType.ASSISTANT_UNREAD_UPDATED,
                mapper.writeValueAsString(wsPayload));
        return new MarkReadView(updated.lastReadSeq(), updated.unreadCount());
    }

    @Transactional
    public void cancelRun(UUID userId, UUID runId) {
        AgentRun run = runs.findById(userId, runId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "run not found"));
        cancellationPort.requestCancel(runId);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("userId", userId.toString());
        payload.put("assistantId", run.assistantId().toString());
        payload.put("runId", run.id().toString());
        outbox.publish(new OutboxEvent(
                UuidV7.next(),
                KafkaTopics.AGGREGATE_ASSISTANT_DISPATCH,
                run.assistantId().toString(),
                KafkaPartitionKeys.forAssistant(run.assistantId()),
                EventType.ASSISTANT_RUN_CANCEL,
                SchemaVersion.V1,
                userId,
                "",
                mapper.writeValueAsString(payload)));
    }

    public List<ToolApprovalView> listApprovals(UUID userId, UUID assistantId, String statusRaw) {
        requireAssistant(userId, assistantId);
        ToolApprovalStatus statusFilter = null;
        if (statusRaw != null && !statusRaw.isBlank()) {
            statusFilter = ToolApprovalStatus.fromWire(statusRaw.trim().toLowerCase(Locale.ROOT));
        }
        return approvals.listByAssistant(userId, assistantId, statusFilter, 50).stream()
                .map(a -> ToolApprovalView.from(a, mapper))
                .toList();
    }

    @Transactional
    public ToolApprovalView decideApproval(UUID userId, UUID approvalId, String decisionRaw, String comment) {
        ToolApprovalStatus decision;
        String norm = decisionRaw == null ? "" : decisionRaw.trim().toLowerCase(Locale.ROOT);
        if ("approve".equals(norm) || "approved".equals(norm)) {
            decision = ToolApprovalStatus.APPROVED;
        } else if ("reject".equals(norm) || "rejected".equals(norm) || "deny".equals(norm)) {
            decision = ToolApprovalStatus.REJECTED;
        } else {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "decision must be approved or rejected");
        }

        Instant now = clock.instant();
        ToolApproval decided = approvals.decide(userId, approvalId, decision, comment == null ? "" : comment.trim(), now)
                .orElseThrow(() -> new ApiException(ErrorCode.CONFLICT, "approval not found, already decided, or expired"));

        Map<String, Object> dispatchPayload = new LinkedHashMap<>();
        dispatchPayload.put("userId", userId.toString());
        dispatchPayload.put("assistantId", decided.assistantId().toString());
        dispatchPayload.put("approvalId", decided.id().toString());
        dispatchPayload.put("decision", decided.status().wireValue());
        dispatchPayload.put("comment", decided.decidedNote());

        outbox.publish(new OutboxEvent(
                UuidV7.next(),
                KafkaTopics.AGGREGATE_ASSISTANT_DISPATCH,
                decided.assistantId().toString(),
                KafkaPartitionKeys.forAssistant(decided.assistantId()),
                EventType.ASSISTANT_APPROVAL_DECIDED,
                SchemaVersion.V1,
                userId,
                "",
                mapper.writeValueAsString(dispatchPayload)));

        ToolApprovalView view = ToolApprovalView.from(decided, mapper);
        wsPublisher.publishToUser(
                userId,
                decided.assistantId(),
                WsEventType.APPROVAL_RESOLVED,
                mapper.writeValueAsString(view));
        return view;
    }

    private Assistant requireAssistant(UUID userId, UUID assistantId) {
        return assistants.findById(userId, assistantId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "assistant not found"));
    }

    private AssistantView toViewWithLastMessage(UUID userId, Assistant assistant) {
        MessageView lastMsg = null;
        if (assistant.lastSeq() > 0) {
            List<AssistantMessage> recent = assistants.listMessagesBeforeSeq(userId, assistant.id(), Long.MAX_VALUE, 1);
            if (!recent.isEmpty()) {
                lastMsg = MessageView.from(recent.get(recent.size() - 1), mapper);
            }
        }
        return AssistantView.from(assistant, lastMsg, mapper);
    }

    private int extractCoalesceMs(Assistant assistant) {
        try {
            JsonNode cfg = mapper.readTree(assistant.modelConfig().raw());
            JsonNode c = cfg.has("coalesceMs") ? cfg.get("coalesceMs") : cfg.get("coalesce_ms");
            if (c != null && c.isNumber() && c.asInt() >= 0) {
                return c.asInt();
            }
        } catch (RuntimeException ignored) {
        }
        if (systemSettings != null) {
            return Math.max(0, systemSettings.load().coalesceMs());
        }
        return SystemSettings.DEFAULTS.coalesceMs();
    }

    private static Map<UUID, Long> parseCursors(String raw) {
        Map<UUID, Long> map = new LinkedHashMap<>();
        if (raw == null || raw.isBlank()) {
            return map;
        }
        for (String token : raw.split(",")) {
            String trimmed = token.trim();
            int sep = trimmed.indexOf(':');
            if (sep <= 0 || sep >= trimmed.length() - 1) {
                continue;
            }
            try {
                UUID aid = UUID.fromString(trimmed.substring(0, sep).trim());
                long seq = Long.parseLong(trimmed.substring(sep + 1).trim());
                map.put(aid, Math.max(0L, seq));
            } catch (IllegalArgumentException ignored) {
            }
        }
        return map;
    }

    private static LlmInputItem buildUserContextItem(String text, JsonNode partsNode) {
        List<LlmContentPart> contentParts = new ArrayList<>();
        boolean hasText = false;
        if (text != null && !text.isBlank()) {
            contentParts.add(LlmContentPart.inputText(text));
            hasText = true;
        }
        if (partsNode != null && partsNode.isArray()) {
            for (JsonNode part : partsNode) {
                if (part == null || !part.isObject()) {
                    continue;
                }
                String type = part.path("type").asString("").trim();
                if ("image".equals(type) || "input_image".equals(type)) {
                    String assetIdRaw = part.path("assetId").asString("").trim();
                    if (!assetIdRaw.isEmpty()) {
                        try {
                            UUID assetId = UUID.fromString(assetIdRaw);
                            String filename = part.path("filename").asString(null);
                            String mimeType = part.path("mimeType").asString(null);
                            String detail = part.path("detail").asString("auto");
                            contentParts.add(LlmContentPart.inputImageAsset(assetId, detail, filename, mimeType));
                        } catch (IllegalArgumentException ignored) {
                            // Ignore malformed assetId
                        }
                    }
                } else if ("file".equals(type)) {
                    String filename = part.path("filename").asString("attachment");
                    String assetIdRaw = part.path("assetId").asString("");
                    String label = assetIdRaw.isBlank()
                            ? "[attached file: " + filename + "]"
                            : "[attached file: " + filename + " (assetId=" + assetIdRaw + ")]";
                    contentParts.add(LlmContentPart.inputText(label));
                } else if ("text".equals(type) && !hasText) {
                    String partText = part.path("text").asString("").trim();
                    if (!partText.isEmpty()) {
                        contentParts.add(LlmContentPart.inputText(partText));
                        hasText = true;
                    }
                }
            }
        }
        return contentParts.isEmpty() ? LlmInputItem.userText(text == null ? "" : text) : LlmInputItem.userMessage(contentParts);
    }

    private static RawJson defaultToolConfig() {
        return new RawJson("""
                {"tavilyEnabled":false,"mcpIds":[],"reviewPolicy":"default"}
                """);
    }

    private static JsonNode parseRawJson(RawJson json, ObjectMapper mapper) {
        try {
            return mapper.readTree(json.raw());
        } catch (RuntimeException ex) {
            return mapper.createObjectNode();
        }
    }

    private static JsonNode parseJsonArray(RawJson obj, ObjectMapper mapper) {
        try {
            return mapper.readTree(obj.raw());
        } catch (RuntimeException ex) {
            return mapper.createArrayNode();
        }
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v.trim();
            }
        }
        return "";
    }

    private static String firstNonNull(String a, String b) {
        return a != null ? a : (b == null ? "" : b);
    }
}
