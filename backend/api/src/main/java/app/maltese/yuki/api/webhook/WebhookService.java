package app.maltese.yuki.api.webhook;

import app.maltese.yuki.common.id.UuidV7;
import app.maltese.yuki.agent.context.ContextItemCodec;
import app.maltese.yuki.api.error.ApiException;
import app.maltese.yuki.api.error.ErrorCode;
import app.maltese.yuki.common.event.EventType;
import app.maltese.yuki.common.event.SchemaVersion;
import app.maltese.yuki.common.kafka.KafkaPartitionKeys;
import app.maltese.yuki.common.kafka.KafkaTopics;
import app.maltese.yuki.common.workflow.WorkflowIds;
import app.maltese.yuki.domain.agent.AgentRunRepository;
import app.maltese.yuki.domain.agent.ContextItemType;
import app.maltese.yuki.domain.agent.ContextRepository;
import app.maltese.yuki.domain.agent.NewAgentRun;
import app.maltese.yuki.domain.agent.NewContextItem;
import app.maltese.yuki.domain.agent.TriggerType;
import app.maltese.yuki.domain.assistant.Assistant;
import app.maltese.yuki.domain.assistant.AssistantRepository;
import app.maltese.yuki.domain.assistant.AssistantWebhook;
import app.maltese.yuki.domain.assistant.AssistantWebhookRepository;
import app.maltese.yuki.domain.assistant.AssistantWebhookUpdate;
import app.maltese.yuki.domain.assistant.NewAssistantWebhook;
import app.maltese.yuki.domain.llm.LlmInputItem;
import app.maltese.yuki.domain.llm.RateLimitPort;
import app.maltese.yuki.domain.outbox.OutboxEvent;
import app.maltese.yuki.domain.outbox.OutboxRepository;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class WebhookService {

    private static final SecureRandom RNG = new SecureRandom();
    private static final int MAX_PAYLOAD_CHARS = 32_768;
    private static final int WEBHOOK_RPM_LIMIT = 60;

    public record WebhookView(
            UUID id,
            UUID userId,
            UUID assistantId,
            String name,
            String description,
            String token,
            String tokenPrefix,
            String path,
            boolean enabled,
            boolean disabledByAdmin,
            long triggerCount,
            Instant lastTriggeredAt,
            String lastStatus,
            String lastError,
            Instant createdAt,
            Instant updatedAt
    ) {
        static WebhookView from(AssistantWebhook w, String plainToken) {
            return new WebhookView(
                    w.id(),
                    w.userId(),
                    w.assistantId(),
                    w.name(),
                    w.description(),
                    plainToken,
                    w.tokenPrefix(),
                    plainToken == null ? null : "/api/v1/hooks/" + plainToken,
                    w.enabled(),
                    w.disabledByAdmin(),
                    w.triggerCount(),
                    w.lastTriggeredAt(),
                    w.lastStatus(),
                    w.lastError().isBlank() ? null : w.lastError(),
                    w.createdAt(),
                    w.updatedAt());
        }
    }

    private final AssistantRepository assistants;
    private final AssistantWebhookRepository webhooks;
    private final AgentRunRepository runs;
    private final ContextRepository contexts;
    private final OutboxRepository outbox;
    private final RateLimitPort rateLimiter;
    private final ContextItemCodec codec;
    private final ObjectMapper mapper;
    private final Clock clock;

    public WebhookService(
            AssistantRepository assistants,
            AssistantWebhookRepository webhooks,
            AgentRunRepository runs,
            ContextRepository contexts,
            OutboxRepository outbox,
            RateLimitPort rateLimiter,
            ContextItemCodec codec,
            ObjectMapper mapper,
            Clock clock) {
        this.assistants = DomainPreconditions.requireNonNull(assistants, "assistants");
        this.webhooks = DomainPreconditions.requireNonNull(webhooks, "webhooks");
        this.runs = DomainPreconditions.requireNonNull(runs, "runs");
        this.contexts = DomainPreconditions.requireNonNull(contexts, "contexts");
        this.outbox = DomainPreconditions.requireNonNull(outbox, "outbox");
        this.rateLimiter = rateLimiter;
        this.codec = codec == null ? new ContextItemCodec(mapper) : codec;
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    public List<WebhookView> listByAssistant(UUID userId, UUID assistantId) {
        requireAssistant(userId, assistantId);
        return webhooks.listByAssistant(userId, assistantId).stream()
                .map(w -> WebhookView.from(w, null))
                .toList();
    }

    @Transactional
    public WebhookView create(UUID userId, UUID assistantId, String name, String description, Boolean enabled) {
        requireAssistant(userId, assistantId);
        if (name == null || name.isBlank()) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "webhook name is required");
        }
        String plainToken = generateToken();
        String hash = sha256Hex(plainToken);
        String prefix = plainToken.substring(0, Math.min(12, plainToken.length()));

        AssistantWebhook created = webhooks.create(new NewAssistantWebhook(
                userId, assistantId, name.trim(), description == null ? "" : description.trim(), hash, prefix));
        if (Boolean.FALSE.equals(enabled)) {
            created = webhooks.update(userId, created.id(), new AssistantWebhookUpdate(null, null, false))
                    .orElse(created);
        }
        return WebhookView.from(created, plainToken);
    }

    @Transactional
    public WebhookView update(UUID userId, UUID webhookId, String name, String description, Boolean enabled) {
        AssistantWebhook updated = webhooks.update(
                userId, webhookId, new AssistantWebhookUpdate(name, description, enabled))
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "webhook not found"));
        return WebhookView.from(updated, null);
    }

    @Transactional
    public WebhookView rotate(UUID userId, UUID webhookId) {
        String plainToken = generateToken();
        String hash = sha256Hex(plainToken);
        String prefix = plainToken.substring(0, Math.min(12, plainToken.length()));
        AssistantWebhook rotated = webhooks.rotateToken(userId, webhookId, hash, prefix)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "webhook not found"));
        return WebhookView.from(rotated, plainToken);
    }

    @Transactional
    public void delete(UUID userId, UUID webhookId) {
        if (!webhooks.softDelete(userId, webhookId)) {
            throw new ApiException(ErrorCode.NOT_FOUND, "webhook not found");
        }
    }

    @Transactional
    public Map<String, Object> triggerPublic(String rawToken, String rawBody) {
        if (rawToken == null || rawToken.isBlank()) {
            throw new ApiException(ErrorCode.UNAUTHORIZED, "invalid webhook token");
        }
        AssistantWebhook webhook = webhooks.findActiveByTokenHash(sha256Hex(rawToken.trim()))
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "webhook not found or disabled"));

        if (rateLimiter != null) {
            RateLimitPort.LimitDecision decision = rateLimiter.tryAcquire(
                    "webhook", webhook.id().toString(), WEBHOOK_RPM_LIMIT, 0L, 0L);
            if (!decision.allowed()) {
                throw new ApiException(ErrorCode.RATE_LIMITED, "webhook rate limit exceeded");
            }
        }

        Assistant assistant = assistants.findById(webhook.userId(), webhook.assistantId())
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "assistant not found"));

        String body = rawBody == null ? "" : rawBody.trim();
        if (body.length() > MAX_PAYLOAD_CHARS) {
            body = body.substring(0, MAX_PAYLOAD_CHARS) + "...(truncated)";
        }
        String notice = "Inbound webhook '" + webhook.name() + "' triggered:\n"
                + (body.isEmpty() ? "(empty payload)" : body);

        UUID runId = UuidV7.next();
        String workflowId = WorkflowIds.assistantLoop(webhook.userId(), webhook.assistantId());
        runs.create(new NewAgentRun(
                runId, webhook.userId(), webhook.assistantId(), runId, null, 0,
                "main", workflowId, TriggerType.WEBHOOK));

        String ctxPayload = codec.encode(LlmInputItem.userText(notice));
        contexts.appendItems(List.of(new NewContextItem(
                webhook.userId(),
                webhook.assistantId(),
                runId,
                assistant.currentEpoch(),
                0,
                ContextItemType.USER_MESSAGE,
                null,
                null,
                ctxPayload,
                notice,
                Math.max(1, (notice.length() + 3) / 4))));

        Map<String, Object> dispatchPayload = new LinkedHashMap<>();
        dispatchPayload.put("userId", webhook.userId().toString());
        dispatchPayload.put("assistantId", webhook.assistantId().toString());
        dispatchPayload.put("runId", runId.toString());
        dispatchPayload.put("contentText", notice);
        dispatchPayload.put("triggerType", TriggerType.WEBHOOK.wireValue());
        dispatchPayload.put("scheduleNotice", notice);
        dispatchPayload.put("coalesceMs", 0);

        outbox.publish(new OutboxEvent(
                UuidV7.next(),
                KafkaTopics.AGGREGATE_ASSISTANT_DISPATCH,
                webhook.assistantId().toString(),
                KafkaPartitionKeys.forAssistant(webhook.assistantId()),
                EventType.ASSISTANT_WEBHOOK_TRIGGERED,
                SchemaVersion.V1,
                webhook.userId(),
                "",
                mapper.writeValueAsString(dispatchPayload)));

        webhooks.recordTrigger(webhook.id(), clock.instant(), "accepted", "");
        return Map.of(
                "accepted", true,
                "runId", runId.toString(),
                "webhookId", webhook.id().toString());
    }

    private void requireAssistant(UUID userId, UUID assistantId) {
        assistants.findById(userId, assistantId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "assistant not found"));
    }

    private static String generateToken() {
        byte[] raw = new byte[32];
        RNG.nextBytes(raw);
        return "ywh_" + Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
    }

    public static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
