package app.maltese.yuki.api.admin;

import app.maltese.yuki.api.cache.CacheInvalidationPublisher;
import app.maltese.yuki.api.cache.CachedAssistantTemplateRepository;
import app.maltese.yuki.api.cache.CachedModelCatalogRepository;
import app.maltese.yuki.api.error.ApiException;
import app.maltese.yuki.api.error.ErrorCode;
import app.maltese.yuki.common.crypto.CredentialCipher;
import app.maltese.yuki.common.crypto.EncryptedSecret;
import app.maltese.yuki.domain.admin.AdminApprovalSummary;
import app.maltese.yuki.domain.admin.AdminConsoleRepository;
import app.maltese.yuki.domain.admin.AdminCreditAccountSummary;
import app.maltese.yuki.domain.admin.AdminRunSummary;
import app.maltese.yuki.domain.admin.AdminRunTrace;
import app.maltese.yuki.domain.admin.AdminToolCallSummary;
import app.maltese.yuki.domain.admin.AdminUserSummary;
import app.maltese.yuki.domain.admin.AdminWebhookSummary;
import app.maltese.yuki.domain.assistant.AssistantTemplate;
import app.maltese.yuki.domain.audit.AuditEventRepository;
import app.maltese.yuki.domain.audit.NewAuditEvent;
import app.maltese.yuki.domain.billing.CreditLedgerEntry;
import app.maltese.yuki.domain.billing.CreditRepository;
import app.maltese.yuki.domain.catalog.ModelPrice;
import app.maltese.yuki.domain.catalog.ModelProvider;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.JsonObject;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class AdminConsoleService {

    private static final Set<String> VALID_USER_STATUSES = Set.of("active", "suspended");
    private static final Set<String> VALID_CREDIT_STATUSES = Set.of("active", "frozen");

    public record TemplateView(
            UUID id,
            String name,
            String avatarUrl,
            String bio,
            String systemPrompt,
            String defaultModelName,
            JsonNode defaultModelConfig,
            JsonNode defaultToolConfig,
            int sortOrder,
            boolean enabled,
            Instant createdAt,
            Instant updatedAt
    ) {
    }

    public record CreditLedgerView(
            long id,
            UUID userId,
            long deltaUsdMicros,
            long balanceAfterUsdMicros,
            String kind,
            String sourceType,
            String reason,
            String productKey,
            Instant createdAt
    ) {
    }

    private final AdminConsoleRepository adminRepository;
    private final CreditRepository creditRepository;
    private final AuditEventRepository auditRepository;
    private final CachedAssistantTemplateRepository cachedTemplates;
    private final CachedModelCatalogRepository cachedCatalog;
    private final CacheInvalidationPublisher invalidationPublisher;
    private final CredentialCipher cipher;
    private final ObjectMapper mapper;

    public AdminConsoleService(
            AdminConsoleRepository adminRepository,
            CreditRepository creditRepository,
            AuditEventRepository auditRepository,
            CachedAssistantTemplateRepository cachedTemplates,
            CachedModelCatalogRepository cachedCatalog,
            CacheInvalidationPublisher invalidationPublisher,
            CredentialCipher cipher,
            ObjectMapper mapper) {
        this.adminRepository = DomainPreconditions.requireNonNull(adminRepository, "adminRepository");
        this.creditRepository = creditRepository;
        this.auditRepository = auditRepository;
        this.cachedTemplates = cachedTemplates;
        this.cachedCatalog = cachedCatalog;
        this.invalidationPublisher = invalidationPublisher;
        this.cipher = cipher;
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
    }

    public List<AdminUserSummary> listUsers(String q, String status, int limit, int offset) {
        return adminRepository.listUsers(q, status, limit, offset);
    }

    public AdminUserSummary updateUser(UUID adminId, UUID userId, String status, String displayName) {
        if (status != null && !status.isBlank() && !VALID_USER_STATUSES.contains(status.trim())) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "status must be active or suspended");
        }
        AdminUserSummary updated = adminRepository.updateUser(userId, status, displayName)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "user not found"));
        recordAdminAudit(
                adminId, userId, "user", "admin.user.updated",
                "suspended".equals(updated.status()) ? "high" : "info",
                "user", userId.toString(),
                Map.of("status", updated.status(), "displayName", updated.displayName()));
        return updated;
    }

    public List<AdminCreditAccountSummary> listCreditAccounts(String q, String status, int limit, int offset) {
        return adminRepository.listCreditAccounts(q, status, limit, offset);
    }

    public List<CreditLedgerView> listUserCreditLedger(UUID userId, Long beforeId, int limit) {
        if (creditRepository == null) {
            return List.of();
        }
        int bounded = Math.max(1, Math.min(limit <= 0 ? 50 : limit, 200));
        return creditRepository.listLedger(userId, null, beforeId, bounded).stream()
                .map(AdminConsoleService::toLedgerView)
                .toList();
    }

    public AdminCreditAccountSummary updateCreditAccountStatus(
            UUID adminId, UUID userId, String status, String frozenReason) {
        if (status == null || !VALID_CREDIT_STATUSES.contains(status.trim())) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "status must be active or frozen");
        }
        AdminCreditAccountSummary updated = adminRepository
                .updateCreditAccountStatus(userId, status.trim(), frozenReason)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "credit account not found"));
        recordAdminAudit(
                adminId, userId, "billing", "admin.credits.status_updated",
                "frozen".equals(updated.status()) ? "high" : "info",
                "user", userId.toString(),
                Map.of("status", updated.status(), "reason", updated.frozenReason()));
        return updated;
    }

    public List<TemplateView> listAllTemplates() {
        return adminRepository.listAllTemplates().stream().map(this::toTemplateView).toList();
    }

    public TemplateView createTemplate(
            UUID adminId,
            String name,
            String avatarUrl,
            String bio,
            String systemPrompt,
            String defaultModelName,
            JsonNode defaultModelConfig,
            JsonNode defaultToolConfig,
            int sortOrder,
            boolean enabled) {
        if (name == null || name.isBlank()) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "name must not be blank");
        }
        AssistantTemplate created = adminRepository.createTemplate(
                name.trim(),
                avatarUrl,
                bio,
                systemPrompt,
                defaultModelName,
                toJsonObject(defaultModelConfig),
                toJsonObject(defaultToolConfig),
                sortOrder,
                enabled);
        invalidateTemplates();
        recordAdminAudit(adminId, null, "general", "admin.template.created", "info",
                "assistant_template", created.id().toString(), Map.of("name", created.name()));
        return toTemplateView(created);
    }

    public TemplateView updateTemplate(
            UUID adminId,
            UUID templateId,
            String name,
            String avatarUrl,
            String bio,
            String systemPrompt,
            String defaultModelName,
            JsonNode defaultModelConfig,
            JsonNode defaultToolConfig,
            Integer sortOrder,
            Boolean enabled) {
        AssistantTemplate updated = adminRepository.updateTemplate(
                        templateId,
                        name,
                        avatarUrl,
                        bio,
                        systemPrompt,
                        defaultModelName,
                        defaultModelConfig == null ? null : toJsonObject(defaultModelConfig),
                        defaultToolConfig == null ? null : toJsonObject(defaultToolConfig),
                        sortOrder,
                        enabled)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "assistant template not found"));
        invalidateTemplates();
        recordAdminAudit(adminId, null, "general", "admin.template.updated", "info",
                "assistant_template", updated.id().toString(), Map.of("name", updated.name()));
        return toTemplateView(updated);
    }

    public void deleteTemplate(UUID adminId, UUID templateId) {
        if (!adminRepository.deleteTemplate(templateId)) {
            throw new ApiException(ErrorCode.NOT_FOUND, "assistant template not found");
        }
        invalidateTemplates();
        recordAdminAudit(adminId, null, "general", "admin.template.deleted", "warn",
                "assistant_template", templateId.toString(), Map.of());
    }

    public List<AdminRunSummary> listRuns(String status, Integer minSteps, int limit, int offset) {
        return adminRepository.listRuns(status, minSteps, limit, offset);
    }

    public AdminRunTrace getRunTrace(UUID runId) {
        return adminRepository.getRunTrace(runId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "agent run not found"));
    }

    public List<AdminToolCallSummary> listToolCalls(
            String status, String reviewDecision, String toolName, int limit, int offset) {
        return adminRepository.listToolCalls(status, reviewDecision, toolName, limit, offset);
    }

    public List<AdminApprovalSummary> listApprovals(String status, int limit, int offset) {
        return adminRepository.listApprovals(status, limit, offset);
    }

    public List<AdminWebhookSummary> listWebhooks(String q, int limit, int offset) {
        return adminRepository.listWebhooks(q, limit, offset);
    }

    public AdminWebhookSummary updateWebhookAdminDisabled(UUID adminId, UUID webhookId, boolean disabledByAdmin) {
        AdminWebhookSummary updated = adminRepository.updateWebhookAdminDisabled(webhookId, disabledByAdmin)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "webhook not found"));
        recordAdminAudit(
                adminId, updated.userId(), "general", "admin.webhook.updated",
                disabledByAdmin ? "warn" : "info",
                "webhook", webhookId.toString(),
                Map.of("disabledByAdmin", disabledByAdmin, "name", updated.name()));
        return updated;
    }

    public List<ModelPrice> listModelPrices(String modelName, int limit) {
        return adminRepository.listModelPrices(modelName, limit);
    }

    public ModelProvider updateProvider(
            UUID adminId,
            UUID providerId,
            String name,
            String baseUrl,
            String apiKey,
            Integer weight,
            Integer priority,
            Boolean enabled,
            Integer rpmLimit,
            Long tpmLimit) {
        String encKey = null;
        String keyVersion = null;
        if (apiKey != null && !apiKey.isBlank()) {
            if (cipher == null) {
                throw new ApiException(ErrorCode.INTERNAL_ERROR, "credential cipher unavailable");
            }
            EncryptedSecret secret = cipher.encrypt(apiKey.trim());
            encKey = secret.ciphertext();
            keyVersion = secret.keyVersion();
        }
        ModelProvider updated = adminRepository.updateProvider(
                        providerId, name, baseUrl, encKey, keyVersion, weight, priority, enabled, rpmLimit, tpmLimit)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "provider not found"));
        invalidateCatalog();
        recordAdminAudit(adminId, null, "general", "admin.provider.updated", "info",
                "provider", providerId.toString(), Map.of("name", updated.name(), "enabled", updated.enabled()));
        return updated;
    }

    public void deleteProvider(UUID adminId, UUID providerId) {
        if (!adminRepository.deleteProvider(providerId)) {
            throw new ApiException(ErrorCode.NOT_FOUND, "provider not found");
        }
        invalidateCatalog();
        recordAdminAudit(adminId, null, "general", "admin.provider.deleted", "high",
                "provider", providerId.toString(), Map.of());
    }

    private void invalidateTemplates() {
        if (cachedTemplates != null) {
            cachedTemplates.invalidateLocal();
        }
        if (invalidationPublisher != null) {
            invalidationPublisher.publish(CacheInvalidationPublisher.SCOPE_ASSISTANT_TEMPLATES);
        }
    }

    private void invalidateCatalog() {
        if (cachedCatalog != null) {
            cachedCatalog.invalidateLocal();
        }
        if (invalidationPublisher != null) {
            invalidationPublisher.publish(CacheInvalidationPublisher.SCOPE_MODEL_CATALOG);
        }
    }

    private void recordAdminAudit(
            UUID adminId,
            UUID targetUserId,
            String category,
            String action,
            String severity,
            String resourceType,
            String resourceId,
            Map<String, Object> metadata) {
        if (auditRepository == null) {
            return;
        }
        try {
            auditRepository.record(new NewAuditEvent(
                    UUID.randomUUID(),
                    targetUserId,
                    "admin",
                    adminId == null ? "" : adminId.toString(),
                    category,
                    action,
                    severity,
                    "success",
                    resourceType,
                    resourceId,
                    mapper.writeValueAsString(metadata)));
        } catch (RuntimeException ignored) {
        }
    }

    private TemplateView toTemplateView(AssistantTemplate t) {
        return new TemplateView(
                t.id(),
                t.name(),
                t.avatarUrl(),
                t.bio(),
                t.systemPrompt(),
                t.defaultModelName(),
                parseJson(t.defaultModelConfig()),
                parseJson(t.defaultToolConfig()),
                t.sortOrder(),
                t.enabled(),
                t.createdAt(),
                t.updatedAt());
    }

    private JsonObject toJsonObject(JsonNode node) {
        if (node == null || node.isNull()) {
            return JsonObject.EMPTY_OBJECT;
        }
        return new JsonObject(mapper.writeValueAsString(node));
    }

    private JsonNode parseJson(JsonObject obj) {
        try {
            return mapper.readTree(obj == null ? "{}" : obj.raw());
        } catch (Exception ex) {
            return mapper.createObjectNode();
        }
    }

    private static CreditLedgerView toLedgerView(CreditLedgerEntry e) {
        return new CreditLedgerView(
                e.id(),
                e.userId(),
                e.delta().micros(),
                e.balanceAfter().micros(),
                e.kind().wireValue(),
                e.sourceType().wireValue(),
                e.reason(),
                e.productKey(),
                e.createdAt());
    }
}
