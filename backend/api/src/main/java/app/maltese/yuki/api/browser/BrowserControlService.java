package app.maltese.yuki.api.browser;

import app.maltese.yuki.api.error.ApiException;
import app.maltese.yuki.api.error.ErrorCode;
import app.maltese.yuki.common.event.EventType;
import app.maltese.yuki.common.event.SchemaVersion;
import app.maltese.yuki.common.id.UuidV7;
import app.maltese.yuki.common.kafka.KafkaPartitionKeys;
import app.maltese.yuki.common.kafka.KafkaTopics;
import app.maltese.yuki.domain.agent.WsEventPublisher;
import app.maltese.yuki.domain.agent.WsEventType;
import app.maltese.yuki.domain.assistant.AssistantRepository;
import app.maltese.yuki.domain.browser.BrowserLockPort;
import app.maltese.yuki.domain.browser.BrowserProvider;
import app.maltese.yuki.domain.browser.BrowserSandbox;
import app.maltese.yuki.domain.browser.BrowserTakeover;
import app.maltese.yuki.domain.browser.BrowserTakeoverRepository;
import app.maltese.yuki.domain.browser.BrowserTakeoverStatus;
import app.maltese.yuki.domain.outbox.OutboxEvent;
import app.maltese.yuki.domain.outbox.OutboxRepository;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Control-plane service for per-assistant browser sandbox lifecycle, short-lived viewer ticket
 * issuance, and human takeover resolution. Secret fields ({@code dekWrapped}, {@code envdTokenEnc},
 * {@code trafficTokenEnc}) are never serialized to API responses.
 */
public final class BrowserControlService {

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
    private final ObjectMapper mapper;

    public BrowserControlService(
            AssistantRepository assistantRepository,
            BrowserProvider browserProvider) {
        this(assistantRepository, browserProvider, null, null, null, null, new ObjectMapper());
    }

    public BrowserControlService(
            AssistantRepository assistantRepository,
            BrowserProvider browserProvider,
            BrowserTakeoverRepository takeoverRepository,
            BrowserLockPort lockPort,
            OutboxRepository outboxRepository,
            WsEventPublisher wsPublisher,
            ObjectMapper mapper) {
        this.assistantRepository = assistantRepository;
        this.browserProvider = DomainPreconditions.requireNonNull(browserProvider, "browserProvider");
        this.takeoverRepository = takeoverRepository;
        this.lockPort = lockPort;
        this.outboxRepository = outboxRepository;
        this.wsPublisher = wsPublisher == null ? WsEventPublisher.noop() : wsPublisher;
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
        BrowserTakeoverView pending = findPendingTakeover(userId, assistantId).orElse(null);
        return new BrowserStartResultView(
                BrowserSandboxView.from(started.browser()),
                BrowserViewerView.from(started.viewer()),
                pending);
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
        if (takeoverRepository == null) {
            return Optional.empty();
        }
        return takeoverRepository.findLatestPending(userId, assistantId)
                .filter(t -> t.expiresAt().isAfter(Instant.now()))
                .map(BrowserTakeoverView::from);
    }

    public BrowserTakeoverView resolveTakeover(
            UUID userId,
            UUID assistantId,
            UUID takeoverId,
            String actionRaw,
            String note) {
        requireEnabled();
        requireOwnedAssistant(userId, assistantId);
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

        return BrowserTakeoverView.from(resolved);
    }

    private void requireEnabled() {
        if (!browserProvider.isEnabled()) {
            throw new ApiException(ErrorCode.BROWSER_DISABLED, "Browser sandbox is currently disabled");
        }
    }

    private void requireOwnedAssistant(UUID userId, UUID assistantId) {
        if (assistantRepository != null && assistantRepository.findById(userId, assistantId).isEmpty()) {
            throw new ApiException(ErrorCode.NOT_FOUND, "Assistant not found");
        }
    }
}
