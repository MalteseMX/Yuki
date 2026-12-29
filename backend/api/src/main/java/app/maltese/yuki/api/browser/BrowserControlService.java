package app.maltese.yuki.api.browser;

import app.maltese.yuki.agent.context.ContextItemCodec;
import app.maltese.yuki.api.error.ApiException;
import app.maltese.yuki.api.error.ErrorCode;
import app.maltese.yuki.common.event.EventType;
import app.maltese.yuki.common.event.SchemaVersion;
import app.maltese.yuki.common.id.UuidV7;
import app.maltese.yuki.common.kafka.KafkaPartitionKeys;
import app.maltese.yuki.common.kafka.KafkaTopics;
import app.maltese.yuki.common.text.TokenEstimator;
import app.maltese.yuki.common.workflow.WorkflowIds;
import app.maltese.yuki.domain.agent.AgentRun;
import app.maltese.yuki.domain.agent.AgentRunRepository;
import app.maltese.yuki.domain.agent.ContextItemType;
import app.maltese.yuki.domain.agent.ContextRepository;
import app.maltese.yuki.domain.agent.NewAgentRun;
import app.maltese.yuki.domain.agent.NewContextItem;
import app.maltese.yuki.domain.agent.TriggerType;
import app.maltese.yuki.domain.agent.WsEventPublisher;
import app.maltese.yuki.domain.agent.WsEventType;
import app.maltese.yuki.domain.assistant.Assistant;
import app.maltese.yuki.domain.assistant.AssistantRepository;
import app.maltese.yuki.domain.browser.BrowserLockPort;
import app.maltese.yuki.domain.browser.BrowserProvider;
import app.maltese.yuki.domain.browser.BrowserSandbox;
import app.maltese.yuki.domain.browser.BrowserTakeover;
import app.maltese.yuki.domain.browser.BrowserTakeoverRepository;
import app.maltese.yuki.domain.browser.BrowserTakeoverStatus;
import app.maltese.yuki.domain.browser.NewBrowserTakeover;
import app.maltese.yuki.domain.llm.LlmInputItem;
import app.maltese.yuki.domain.outbox.OutboxEvent;
import app.maltese.yuki.domain.outbox.OutboxRepository;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Control-plane service for per-assistant browser sandbox lifecycle, short-lived viewer ticket
 * issuance, human-initiated interrupt takeover, and takeover resolution. Secret fields
 * ({@code dekWrapped}, {@code envdTokenEnc}, {@code trafficTokenEnc}) are never serialized to
 * API responses.
 */
public final class BrowserControlService {

    private static final Duration USER_TAKEOVER_TTL = Duration.ofMinutes(15);

    public record BrowserSandboxView(
            UUID id,
            UUID userId,
            UUID assistantId,
            String externalId,
            String templateId,
            String status,
            String errorMessage,
            Instant lastStartedAt,
            Instant lastActiveAt,
            Instant pausedAt,
            Instant lastBackupAt,
            Instant createdAt,
            Instant updatedAt
    ) {
        public static BrowserSandboxView from(BrowserSandbox sandbox) {
            return new BrowserSandboxView(
                    sandbox.id(),
                    sandbox.userId(),
                    sandbox.assistantId(),
                    sandbox.externalId(),
                    sandbox.templateId(),
                    sandbox.status().wireValue(),
                    sandbox.errorMessage(),
                    sandbox.lastStartedAt(),
                    sandbox.lastActiveAt(),
                    sandbox.pausedAt(),
                    sandbox.lastBackupAt(),
                    sandbox.createdAt(),
                    sandbox.updatedAt());
        }
    }

    public record BrowserViewerView(
            String rfbWsUrl,
            String controlWsUrl,
            String vncPassword,
            Instant expiresAt,
            long runtimeRemainingSec
    ) {
        public static BrowserViewerView from(BrowserProvider.ViewerTicket ticket) {
            return new BrowserViewerView(
                    ticket.rfbWsUrl(),
                    ticket.controlWsUrl(),
                    ticket.vncPassword(),
                    ticket.expiresAt(),
                    ticket.runtimeRemainingSec());
        }
    }

    public record BrowserTakeoverView(
            UUID id,
            UUID assistantId,
            UUID runId,
            String initiatedBy,
            String reason,
            String instructions,
            String status,
            String resolutionNote,
            Instant expiresAt,
            Instant resolvedAt,
            Instant createdAt
    ) {
        public static BrowserTakeoverView from(BrowserTakeover takeover) {
            return new BrowserTakeoverView(
                    takeover.id(),
                    takeover.assistantId(),
                    takeover.runId(),
                    takeover.initiatedBy(),
                    takeover.reason(),
                    takeover.instructions(),
                    takeover.status().wireValue(),
                    takeover.resolutionNote(),
                    takeover.expiresAt(),
                    takeover.resolvedAt(),
                    takeover.createdAt());
        }
    }

    public record BrowserStartResultView(
            BrowserSandboxView browser,
            BrowserViewerView viewer,
            BrowserTakeoverView pendingTakeover
    ) {
    }

    private final AssistantRepository assistantRepository;
    private final BrowserProvider browserProvider;
    private final BrowserTakeoverRepository takeoverRepository;
    private final BrowserLockPort lockPort;
    private final OutboxRepository outboxRepository;
    private final WsEventPublisher wsPublisher;
    private final AgentRunRepository agentRunRepository;
    private final ContextRepository contextRepository;
    private final ContextItemCodec codec;
    private final ObjectMapper mapper;

    public BrowserControlService(
            AssistantRepository assistantRepository,
            BrowserProvider browserProvider) {
        this(assistantRepository, browserProvider, null, null, null, null, null, null, null, new ObjectMapper());
    }

    public BrowserControlService(
            AssistantRepository assistantRepository,
            BrowserProvider browserProvider,
            BrowserTakeoverRepository takeoverRepository,
            BrowserLockPort lockPort,
            OutboxRepository outboxRepository,
            WsEventPublisher wsPublisher,
            ObjectMapper mapper) {
        this(assistantRepository, browserProvider, takeoverRepository, lockPort, outboxRepository,
                wsPublisher, null, null, null, mapper);
    }

    public BrowserControlService(
            AssistantRepository assistantRepository,
            BrowserProvider browserProvider,
            BrowserTakeoverRepository takeoverRepository,
            BrowserLockPort lockPort,
            OutboxRepository outboxRepository,
            WsEventPublisher wsPublisher,
            AgentRunRepository agentRunRepository,
            ContextRepository contextRepository,
            ContextItemCodec codec,
            ObjectMapper mapper) {
        this.assistantRepository = assistantRepository;
        this.browserProvider = DomainPreconditions.requireNonNull(browserProvider, "browserProvider");
        this.takeoverRepository = takeoverRepository;
        this.lockPort = lockPort;
        this.outboxRepository = outboxRepository;
        this.wsPublisher = wsPublisher == null ? WsEventPublisher.noop() : wsPublisher;
        this.agentRunRepository = agentRunRepository;
        this.contextRepository = contextRepository;
        this.codec = codec;
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
    }

    public BrowserSandboxView getBrowser(UUID userId, UUID assistantId) {
        requireEnabled();
        requireOwnedAssistant(userId, assistantId);
        return BrowserSandboxView.from(browserProvider.getStatus(userId, assistantId));
    }

    public BrowserStartResultView startBrowser(UUID userId, UUID assistantId) {
        requireEnabled();
        requireOwnedAssistant(userId, assistantId);
        BrowserProvider.StartResult started = browserProvider.startOrResume(userId, assistantId);
        Optional<BrowserTakeover> pendingOpt = findPendingTakeoverRecord(userId, assistantId);
        if (pendingOpt.isPresent() && lockPort != null) {
            BrowserTakeover active = pendingOpt.get();
            Duration remaining = Duration.between(Instant.now(), active.expiresAt());
            if (!remaining.isNegative() && !remaining.isZero()) {
                lockPort.setTakeoverLock(
                        assistantId,
                        active.id(),
                        active.isUserInitiated() ? USER_TAKEOVER_TTL : remaining);
            }
        }
        return new BrowserStartResultView(
                BrowserSandboxView.from(started.browser()),
                BrowserViewerView.from(started.viewer()),
                pendingOpt.map(BrowserTakeoverView::from).orElse(null));
    }

    public BrowserSandboxView pauseBrowser(UUID userId, UUID assistantId) {
        requireEnabled();
        requireOwnedAssistant(userId, assistantId);
        return BrowserSandboxView.from(browserProvider.pauseAndBackup(userId, assistantId));
    }

    public BrowserSandboxView destroyBrowser(UUID userId, UUID assistantId) {
        requireEnabled();
        requireOwnedAssistant(userId, assistantId);
        return BrowserSandboxView.from(browserProvider.destroy(userId, assistantId));
    }

    public Optional<BrowserTakeoverView> findPendingTakeover(UUID userId, UUID assistantId) {
        requireEnabled();
        requireOwnedAssistant(userId, assistantId);
        return findPendingTakeoverRecord(userId, assistantId).map(BrowserTakeoverView::from);
    }

    /**
     * Human-initiated browser interrupt &amp; manual control takeover.
     * Immediately sets the per-assistant Redis takeover lock so any in-flight agent browser
     * tool call fails fast, persists a pending takeover record, and injects an interruption
     * context/steering notice into the active agent loop (if a run is currently executing).
     */
    public BrowserTakeoverView claimTakeover(UUID userId, UUID assistantId, String note) {
        requireEnabled();
        Optional<Assistant> assistantOpt = requireOwnedAssistant(userId, assistantId);
        Instant now = Instant.now();

        Optional<BrowserTakeover> existingOpt = findPendingTakeoverRecord(userId, assistantId);
        if (existingOpt.isPresent()) {
            BrowserTakeover existing = existingOpt.get();
            if (lockPort != null) {
                Duration ttl = existing.isUserInitiated()
                        ? USER_TAKEOVER_TTL
                        : Duration.between(now, existing.expiresAt());
                lockPort.setTakeoverLock(assistantId, existing.id(), ttl);
            }
            return BrowserTakeoverView.from(existing);
        }

        UUID takeoverId = UuidV7.next();
        Instant expiresAt = now.plus(USER_TAKEOVER_TTL);
        String safeNote = note == null ? "" : note.trim();

        Optional<AgentRun> activeRun = agentRunRepository == null
                ? Optional.empty()
                : agentRunRepository.findActiveRootRun(userId, assistantId);
        UUID runId = activeRun.map(AgentRun::id).orElse(BrowserTakeover.NO_ACTIVE_RUN_ID);

        if (lockPort != null) {
            lockPort.setTakeoverLock(assistantId, takeoverId, USER_TAKEOVER_TTL);
        }

        BrowserTakeover takeover;
        if (takeoverRepository != null) {
            takeover = takeoverRepository.create(new NewBrowserTakeover(
                    takeoverId,
                    userId,
                    assistantId,
                    runId,
                    BrowserTakeover.USER_INTERRUPT_TOOL_CALL_ID,
                    BrowserTakeover.USER_INTERRUPT_REASON,
                    safeNote,
                    expiresAt));
        } else {
            takeover = new BrowserTakeover(
                    takeoverId,
                    userId,
                    assistantId,
                    runId,
                    BrowserTakeover.USER_INTERRUPT_TOOL_CALL_ID,
                    BrowserTakeover.USER_INTERRUPT_REASON,
                    safeNote,
                    BrowserTakeoverStatus.PENDING,
                    "",
                    expiresAt,
                    null,
                    now);
        }

        if (activeRun.isPresent()) {
            String interruptText = buildUserInterruptContextText(safeNote);
            int epoch = assistantOpt.map(Assistant::currentEpoch).orElse(1);
            appendContextNote(userId, assistantId, activeRun.get().id(), epoch, interruptText);
            publishSteeringEvent(userId, assistantId, takeover.id(), "browser_takeover_claimed", interruptText);
        }

        publishTakeoverWsEvent(userId, assistantId, takeover, safeNote);
        return BrowserTakeoverView.from(takeover);
    }

    public BrowserTakeoverView resolveTakeover(
            UUID userId,
            UUID assistantId,
            UUID takeoverId,
            String actionRaw,
            String note) {
        return resolveTakeover(userId, assistantId, takeoverId, actionRaw, note, null);
    }

    public BrowserTakeoverView resolveTakeover(
            UUID userId,
            UUID assistantId,
            UUID takeoverId,
            String actionRaw,
            String note,
            Boolean resumeRequested) {
        requireEnabled();
        Optional<Assistant> assistantOpt = requireOwnedAssistant(userId, assistantId);
        if (takeoverRepository == null) {
            throw new ApiException(ErrorCode.NOT_FOUND, "Takeover repository not configured");
        }
        String normalized = actionRaw == null ? "completed" : actionRaw.trim().toLowerCase(Locale.ROOT);
        BrowserTakeoverStatus status = switch (normalized) {
            case "completed", "complete", "done", "approved", "resume" -> BrowserTakeoverStatus.COMPLETED;
            case "cancelled", "cancel", "rejected", "abort" -> BrowserTakeoverStatus.CANCELLED;
            default -> throw new ApiException(ErrorCode.VALIDATION_ERROR, "Unsupported takeover action: " + actionRaw);
        };
        Instant now = Instant.now();
        String safeNote = note == null ? "" : note.trim();
        BrowserTakeover resolved = takeoverRepository.resolve(userId, takeoverId, status, safeNote, now)
                .orElseThrow(() -> new ApiException(ErrorCode.CONFLICT, "Takeover request not found or already resolved"));
        if (!resolved.assistantId().equals(assistantId)) {
            throw new ApiException(ErrorCode.NOT_FOUND, "Takeover request does not belong to this assistant");
        }
        if (lockPort != null) {
            lockPort.clearTakeoverLock(assistantId);
        }

        if (!resolved.isUserInitiated()) {
            if (outboxRepository != null) {
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("userId", userId.toString());
                payload.put("assistantId", assistantId.toString());
                payload.put("approvalId", resolved.id().toString());
                payload.put("decision", status.wireValue());
                payload.put("comment", safeNote);
                outboxRepository.publish(new OutboxEvent(
                        UuidV7.next(),
                        KafkaTopics.AGGREGATE_ASSISTANT_DISPATCH,
                        assistantId.toString(),
                        KafkaPartitionKeys.forAssistant(assistantId),
                        EventType.ASSISTANT_APPROVAL_DECIDED,
                        SchemaVersion.V1,
                        userId,
                        "",
                        mapper.writeValueAsString(payload)));
            }

            Map<String, Object> wsPayload = new LinkedHashMap<>();
            wsPayload.put("approvalId", resolved.id().toString());
            wsPayload.put("takeoverId", resolved.id().toString());
            wsPayload.put("assistantId", assistantId.toString());
            wsPayload.put("status", status.wireValue());
            wsPayload.put("note", safeNote);
            wsPublisher.publishToUser(userId, assistantId, WsEventType.APPROVAL_RESOLVED, mapper.writeValueAsString(wsPayload));
        } else {
            boolean hadActiveRun = !BrowserTakeover.NO_ACTIVE_RUN_ID.equals(resolved.runId());
            boolean shouldResume = status == BrowserTakeoverStatus.COMPLETED
                    && (resumeRequested != null ? resumeRequested : hadActiveRun);
            String handbackText = buildUserHandbackContextText(status, safeNote);
            int epoch = assistantOpt.map(Assistant::currentEpoch).orElse(1);

            Optional<AgentRun> activeRun = agentRunRepository == null
                    ? Optional.empty()
                    : agentRunRepository.findActiveRootRun(userId, assistantId);

            if (shouldResume && outboxRepository != null) {
                if (activeRun.isPresent()) {
                    appendContextNote(userId, assistantId, activeRun.get().id(), epoch, handbackText);
                    publishSteeringEvent(userId, assistantId, resolved.id(), "browser_takeover_handed_back", handbackText);
                } else {
                    UUID nextRunId = UuidV7.next();
                    if (agentRunRepository != null) {
                        agentRunRepository.create(new NewAgentRun(
                                nextRunId,
                                userId,
                                assistantId,
                                nextRunId,
                                null,
                                0,
                                "main",
                                WorkflowIds.assistantLoop(userId, assistantId),
                                TriggerType.USER_MESSAGE));
                    }
                    appendContextNote(userId, assistantId, nextRunId, epoch, handbackText);
                    Map<String, Object> dispatchPayload = new LinkedHashMap<>();
                    dispatchPayload.put("userId", userId.toString());
                    dispatchPayload.put("assistantId", assistantId.toString());
                    dispatchPayload.put("runId", nextRunId.toString());
                    dispatchPayload.put("messageId", resolved.id().toString());
                    dispatchPayload.put("contentText", handbackText);
                    dispatchPayload.put("triggerType", "browser_takeover_handback");
                    dispatchPayload.put("coalesceMs", 0);
                    outboxRepository.publish(new OutboxEvent(
                            UuidV7.next(),
                            KafkaTopics.AGGREGATE_ASSISTANT_DISPATCH,
                            assistantId.toString(),
                            KafkaPartitionKeys.forAssistant(assistantId),
                            EventType.ASSISTANT_MESSAGE_CREATED,
                            SchemaVersion.V1,
                            userId,
                            "",
                            mapper.writeValueAsString(dispatchPayload)));
                }
            } else if (status == BrowserTakeoverStatus.COMPLETED) {
                appendContextNote(
                        userId,
                        assistantId,
                        activeRun.map(AgentRun::id).orElse(null),
                        epoch,
                        handbackText);
            }
        }

        publishTakeoverWsEvent(userId, assistantId, resolved, safeNote);
        return BrowserTakeoverView.from(resolved);
    }

    private Optional<BrowserTakeover> findPendingTakeoverRecord(UUID userId, UUID assistantId) {
        if (takeoverRepository == null) {
            return Optional.empty();
        }
        return takeoverRepository.findLatestPending(userId, assistantId)
                .filter(t -> t.expiresAt().isAfter(Instant.now()));
    }

    private void appendContextNote(UUID userId, UUID assistantId, UUID runId, int epoch, String text) {
        if (contextRepository == null || codec == null || text == null || text.isBlank()) {
            return;
        }
        String payloadJson = codec.encode(LlmInputItem.userText(text));
        int tokens = Math.max(1, TokenEstimator.estimateText(text));
        contextRepository.appendItems(List.of(new NewContextItem(
                userId,
                assistantId,
                runId,
                Math.max(1, epoch),
                0,
                ContextItemType.USER_MESSAGE,
                null,
                null,
                payloadJson,
                text,
                tokens)));
    }

    private void publishSteeringEvent(UUID userId, UUID assistantId, UUID takeoverId, String action, String text) {
        if (outboxRepository == null || text == null || text.isBlank()) {
            return;
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("userId", userId.toString());
        payload.put("assistantId", assistantId.toString());
        payload.put("takeoverId", takeoverId.toString());
        payload.put("action", action);
        payload.put("contentText", text);
        outboxRepository.publish(new OutboxEvent(
                UuidV7.next(),
                KafkaTopics.AGGREGATE_ASSISTANT_DISPATCH,
                assistantId.toString(),
                KafkaPartitionKeys.forAssistant(assistantId),
                EventType.ASSISTANT_STEERING_INJECTED,
                SchemaVersion.V1,
                userId,
                "",
                mapper.writeValueAsString(payload)));
    }

    private void publishTakeoverWsEvent(UUID userId, UUID assistantId, BrowserTakeover takeover, String note) {
        Map<String, Object> wsPayload = new LinkedHashMap<>();
        wsPayload.put("takeoverId", takeover.id().toString());
        wsPayload.put("assistantId", assistantId.toString());
        wsPayload.put("initiatedBy", takeover.initiatedBy());
        wsPayload.put("status", takeover.status().wireValue());
        wsPayload.put("reason", takeover.reason());
        wsPayload.put("note", note == null ? "" : note);
        wsPublisher.publishToUser(
                userId,
                assistantId,
                WsEventType.BROWSER_TAKEOVER_CHANGED,
                mapper.writeValueAsString(wsPayload));
    }

    private static String buildUserInterruptContextText(String note) {
        StringBuilder sb = new StringBuilder(
                "[Browser control interrupted by user] The user manually took over browser control. "
                        + "Stop all browser_* actions immediately, briefly acknowledge if helpful, "
                        + "and wait until the user hands control back.");
        if (note != null && !note.isBlank()) {
            sb.append(" User note: ").append(note);
        }
        return sb.toString();
    }

    private static String buildUserHandbackContextText(BrowserTakeoverStatus status, String note) {
        if (status == BrowserTakeoverStatus.CANCELLED) {
            return "[Browser manual takeover ended] The user exited manual browser control."
                    + (note == null || note.isBlank() ? "" : " User note: " + note);
        }
        StringBuilder sb = new StringBuilder(
                "[Browser control handed back by user] The user finished manual browser interaction "
                        + "and handed control back to you. Call browser_snapshot first to inspect the updated page before continuing.");
        if (note != null && !note.isBlank()) {
            sb.append(" User note: ").append(note);
        }
        return sb.toString();
    }

    private void requireEnabled() {
        if (!browserProvider.isEnabled()) {
            throw new ApiException(ErrorCode.BROWSER_DISABLED, "Browser sandbox is currently disabled");
        }
    }

    private Optional<Assistant> requireOwnedAssistant(UUID userId, UUID assistantId) {
        if (assistantRepository == null) {
            return Optional.empty();
        }
        Assistant assistant = assistantRepository.findById(userId, assistantId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "Assistant not found"));
        return Optional.of(assistant);
    }
}
