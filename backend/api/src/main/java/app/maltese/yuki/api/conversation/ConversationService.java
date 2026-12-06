package app.maltese.yuki.api.conversation;

import app.maltese.yuki.agent.context.ContextItemCodec;
import app.maltese.yuki.api.error.ApiException;
import app.maltese.yuki.api.error.ErrorCode;
import app.maltese.yuki.common.crypto.TokenEstimator;
import app.maltese.yuki.common.event.EventType;
import app.maltese.yuki.common.event.SchemaVersion;
import app.maltese.yuki.common.kafka.KafkaTopics;
import app.maltese.yuki.common.logging.LogFields;
import app.maltese.yuki.common.pagination.PageRequest;
import app.maltese.yuki.domain.agent.AgentRun;
import app.maltese.yuki.domain.agent.AgentRunRepository;
import app.maltese.yuki.domain.agent.ContextItemType;
import app.maltese.yuki.domain.agent.ContextRepository;
import app.maltese.yuki.domain.agent.NewAgentRun;
import app.maltese.yuki.domain.agent.NewContextItem;
import app.maltese.yuki.domain.agent.RunCancellationPort;
import app.maltese.yuki.domain.agent.TriggerType;
import app.maltese.yuki.domain.conversation.Conversation;
import app.maltese.yuki.domain.conversation.ConversationRepository;
import app.maltese.yuki.domain.conversation.ConversationUpdate;
import app.maltese.yuki.domain.conversation.Folder;
import app.maltese.yuki.domain.conversation.FolderRepository;
import app.maltese.yuki.domain.conversation.Message;
import app.maltese.yuki.domain.conversation.MessageRole;
import app.maltese.yuki.domain.conversation.NewConversation;
import app.maltese.yuki.domain.conversation.NewFolder;
import app.maltese.yuki.domain.llm.LlmContentPart;
import app.maltese.yuki.domain.llm.LlmInputItem;
import app.maltese.yuki.domain.outbox.OutboxEvent;
import app.maltese.yuki.domain.outbox.OutboxRepository;
import app.maltese.yuki.domain.shared.JsonObject;
import app.maltese.yuki.domain.shared.PlatformLimits;
import app.maltese.yuki.domain.shared.ReasoningEffort;
import org.slf4j.MDC;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public class ConversationService {

    private static final String DEFAULT_MODEL = "gpt-5.2";

    private final FolderRepository folderRepository;
    private final ConversationRepository conversationRepository;
    private final AgentRunRepository agentRunRepository;
    private final ContextRepository contextRepository;
    private final OutboxRepository outboxRepository;
    private final RunCancellationPort cancellationPort;
    private final ContextItemCodec contextItemCodec;
    private final ObjectMapper mapper;

    public ConversationService(
            FolderRepository folderRepository,
            ConversationRepository conversationRepository,
            AgentRunRepository agentRunRepository,
            ContextRepository contextRepository,
            OutboxRepository outboxRepository,
            RunCancellationPort cancellationPort,
            ContextItemCodec contextItemCodec,
            ObjectMapper mapper) {
        this.folderRepository = folderRepository;
        this.conversationRepository = conversationRepository;
        this.agentRunRepository = agentRunRepository;
        this.contextRepository = contextRepository;
        this.outboxRepository = outboxRepository;
        this.cancellationPort = cancellationPort == null ? RunCancellationPort.noop() : cancellationPort;
        this.contextItemCodec = contextItemCodec == null ? new ContextItemCodec(mapper) : contextItemCodec;
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
    }

    public record PostMessageResult(
            Message message,
            UUID runId,
            boolean steering,
            String streamUrl
    ) {
    }

    public record ContextStatus(
            UUID conversationId,
            int currentEpoch,
            long lastInjectedCoreRev,
            int estimatedTokens,
            int compactThresholdTokens,
            int maxInputTokens,
            double usageRatio,
            UUID activeRunId
    ) {
    }

    // ── Folders ──────────────────────────────────────────────────────────────

    public List<Folder> listFolders(UUID userId) {
        return folderRepository.listByUser(userId);
    }

    public Folder createFolder(UUID userId, String name, String icon, int sortOrder) {
        return folderRepository.create(new NewFolder(userId, name, icon, sortOrder));
    }

    public Folder updateFolder(UUID userId, UUID folderId, String name, String icon, Integer sortOrder) {
        return folderRepository.update(userId, folderId, name, icon, sortOrder)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "folder not found"));
    }

    public void deleteFolder(UUID userId, UUID folderId) {
        if (!folderRepository.softDelete(userId, folderId)) {
            throw new ApiException(ErrorCode.NOT_FOUND, "folder not found");
        }
    }

    // ── Conversations ────────────────────────────────────────────────────────

    public List<Conversation> listConversations(
            UUID userId, UUID folderId, String query, Boolean archived, PageRequest page) {
        return conversationRepository.listRecent(userId, folderId, query, archived, page);
    }

    public Conversation createConversation(
            UUID userId,
            UUID folderId,
            String title,
            String modelName,
            ReasoningEffort reasoningEffort) {
        if (folderId != null && folderRepository.findById(userId, folderId).isEmpty()) {
            throw new ApiException(ErrorCode.NOT_FOUND, "folder not found");
        }
        String effectiveTitle = (title == null || title.isBlank()) ? "New Conversation" : title.trim();
        String effectiveModel = (modelName == null || modelName.isBlank()) ? DEFAULT_MODEL : modelName.trim();
        ReasoningEffort effectiveEffort = reasoningEffort == null ? ReasoningEffort.MEDIUM : reasoningEffort;
        return conversationRepository.create(new NewConversation(
                userId, folderId, effectiveTitle, null,
                effectiveModel, effectiveEffort, JsonObject.EMPTY_OBJECT));
    }

    public Conversation getConversation(UUID userId, UUID conversationId) {
        return conversationRepository.findById(userId, conversationId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "conversation not found"));
    }

    public Conversation updateConversation(UUID userId, UUID conversationId, ConversationUpdate patch) {
        if (patch.folderId() != null && folderRepository.findById(userId, patch.folderId()).isEmpty()) {
            throw new ApiException(ErrorCode.NOT_FOUND, "folder not found");
        }
        return conversationRepository.update(userId, conversationId, patch)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "conversation not found"));
    }

    public void deleteConversation(UUID userId, UUID conversationId) {
        if (!conversationRepository.softDelete(userId, conversationId)) {
            throw new ApiException(ErrorCode.NOT_FOUND, "conversation not found");
        }
    }

    public List<Message> listMessages(
            UUID userId, UUID conversationId, Long afterSeq, Long beforeSeq, int limit) {
        getConversation(userId, conversationId);
        int bounded = Math.max(1, Math.min(200, limit <= 0 ? 50 : limit));
        if (beforeSeq != null && beforeSeq > 0) {
            return conversationRepository.listMessagesBefore(userId, conversationId, beforeSeq, bounded);
        }
        return conversationRepository.listMessages(userId, conversationId, afterSeq == null ? 0L : afterSeq, bounded);
    }

    public ContextStatus getContextStatus(UUID userId, UUID conversationId) {
        Conversation conv = getConversation(userId, conversationId);
        int checkpointTokens = contextRepository.findCheckpoint(conversationId, conv.currentEpoch())
                .map(cp -> cp.tokenCount())
                .orElse(0);
        int itemsTokens = contextRepository.sumEpochTokens(conversationId, conv.currentEpoch());
        int total = checkpointTokens + itemsTokens;
        int maxInput = PlatformLimits.DEFAULT_MAX_INPUT_TOKENS;
        int threshold = PlatformLimits.compactThresholdTokens(maxInput, PlatformLimits.DEFAULT_COMPACT_RATIO);
        double ratio = Math.min(1.0, (double) total / (double) maxInput);
        UUID activeRunId = agentRunRepository.findActiveRootRun(userId, conversationId)
                .map(AgentRun::id)
                .orElse(null);
        return new ContextStatus(
                conversationId,
                conv.currentEpoch(),
                conv.lastInjectedCoreRev(),
                total,
                threshold,
                maxInput,
                ratio,
                activeRunId);
    }

    @Transactional
    public void requestManualCompact(UUID userId, UUID conversationId) {
        getConversation(userId, conversationId);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("conversation_id", conversationId.toString());
        payload.put("user_id", userId.toString());
        outboxRepository.publish(new OutboxEvent(
                UUID.randomUUID(),
                KafkaTopics.AGGREGATE_CONVERSATION_DISPATCH,
                conversationId.toString(),
                conversationId.toString(),
                EventType.CONVERSATION_COMPACT_REQUESTED,
                SchemaVersion.V1,
                userId,
                currentTraceId(),
                mapper.writeValueAsString(payload)));
    }

    /**
     * Atomically appends the user message, creates or reuses the active {@code agent_runs} row
     * (supporting mid-loop steering), writes the L0 {@code context_items} row, and publishes a
     * zero-bloat Debezium Outbox event to {@code yuki.conversation.dispatch}.
     */
    @Transactional
    public PostMessageResult postMessage(
            UUID userId,
            UUID conversationId,
            String contentText,
            List<UUID> mediaAssetIds,
            String modelOverride,
            ReasoningEffort reasoningOverride) {
        String safeText = contentText == null ? "" : contentText.trim();
        List<UUID> assets = mediaAssetIds == null ? List.of() : mediaAssetIds;
        if (safeText.isEmpty() && assets.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "message content or media_asset_ids is required");
        }

        Conversation conv = getConversation(userId, conversationId);
        if ((modelOverride != null && !modelOverride.isBlank()) || reasoningOverride != null) {
            conv = conversationRepository.update(userId, conversationId, new ConversationUpdate(
                    null, false, null, modelOverride, reasoningOverride, null, null)).orElse(conv);
        }

        Optional<AgentRun> activeOpt = agentRunRepository.findActiveRootRun(userId, conversationId);
        boolean steering;
        UUID runId;
        if (activeOpt.isPresent()) {
            steering = true;
            runId = activeOpt.get().id();
        } else {
            steering = false;
            runId = UUID.randomUUID();
            String wfId = "conversation-loop:" + userId + ":" + conversationId;
            agentRunRepository.create(new NewAgentRun(
                    runId, userId, conversationId, runId, null, 0, "main", wfId, TriggerType.USER_MESSAGE));
        }

        List<Map<String, Object>> parts = new ArrayList<>();
        List<LlmContentPart> llmParts = new ArrayList<>();
        if (!safeText.isEmpty()) {
            parts.add(Map.of("type", "text", "text", safeText));
            llmParts.add(LlmContentPart.inputText(safeText));
        }
        for (UUID assetId : assets) {
            parts.add(Map.of("type", "image", "asset_id", assetId.toString()));
            llmParts.add(new LlmContentPart("input_image", null, null, "auto", assetId, null, null));
        }

        String partsJson = mapper.writeValueAsString(parts);
        Message saved = conversationRepository.appendMessage(
                userId, conversationId, runId, MessageRole.USER, safeText, partsJson);

        LlmInputItem llmItem = new LlmInputItem(
                "message", null, "user", llmParts,
                null, null, null, null, null, List.of());
        String ctxPayload = contextItemCodec.encode(llmItem);
        contextRepository.appendItems(List.of(new NewContextItem(
                userId,
                conversationId,
                runId,
                conv.currentEpoch(),
                0,
                ContextItemType.USER_MESSAGE,
                saved.id(),
                null,
                ctxPayload,
                safeText,
                TokenEstimator.estimateText(safeText) + (assets.size() * 256))));

        Map<String, Object> outboxPayload = new LinkedHashMap<>();
        outboxPayload.put("conversation_id", conversationId.toString());
        outboxPayload.put("user_id", userId.toString());
        outboxPayload.put("run_id", runId.toString());
        outboxPayload.put("message_id", saved.id().toString());
        outboxPayload.put("content_text", safeText);
        outboxPayload.put("steering", steering);
        outboxPayload.put("trigger_type", TriggerType.USER_MESSAGE.wireValue());

        outboxRepository.publish(new OutboxEvent(
                UUID.randomUUID(),
                KafkaTopics.AGGREGATE_CONVERSATION_DISPATCH,
                conversationId.toString(),
                conversationId.toString(),
                EventType.CONVERSATION_MESSAGE_CREATED,
                SchemaVersion.V1,
                userId,
                currentTraceId(),
                mapper.writeValueAsString(outboxPayload)));

        String streamUrl = "/api/v1/conversations/" + conversationId + "/runs/" + runId + "/stream";
        return new PostMessageResult(saved, runId, steering, streamUrl);
    }

    @Transactional
    public void cancelRun(UUID userId, UUID conversationId, UUID runId) {
        AgentRun run = agentRunRepository.findById(userId, runId)
                .filter(r -> r.conversationId().equals(conversationId))
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "run not found"));

        cancellationPort.requestCancel(run.id());

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("conversation_id", conversationId.toString());
        payload.put("user_id", userId.toString());
        payload.put("run_id", run.id().toString());

        outboxRepository.publish(new OutboxEvent(
                UUID.randomUUID(),
                KafkaTopics.AGGREGATE_CONVERSATION_DISPATCH,
                conversationId.toString(),
                conversationId.toString(),
                EventType.CONVERSATION_RUN_CANCEL,
                SchemaVersion.V1,
                userId,
                currentTraceId(),
                mapper.writeValueAsString(payload)));
    }

    public List<AgentRun> getRunTrace(UUID userId, UUID conversationId, UUID runId) {
        AgentRun run = agentRunRepository.findById(userId, runId)
                .filter(r -> r.conversationId().equals(conversationId))
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "run not found"));
        return agentRunRepository.listByRootRunId(userId, run.rootRunId());
    }

    private static String currentTraceId() {
        String trace = MDC.get(LogFields.TRACE_ID);
        return trace == null ? "" : trace;
    }
}
