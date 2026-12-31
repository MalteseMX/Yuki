package app.maltese.yuki.api.admin;

import app.maltese.yuki.common.id.UuidV7;
import app.maltese.yuki.runtime.cache.CacheInvalidationPublisher;
import app.maltese.yuki.runtime.cache.CachedAssistantTemplateRepository;
import app.maltese.yuki.runtime.cache.CachedModelCatalogRepository;
import app.maltese.yuki.api.error.ApiException;
import app.maltese.yuki.api.error.ErrorCode;
import app.maltese.yuki.common.crypto.CredentialCipher;
import app.maltese.yuki.common.crypto.EncryptedSecret;
import app.maltese.yuki.common.crypto.SecretMasker;
import app.maltese.yuki.domain.admin.AdminApprovalSummary;
import app.maltese.yuki.domain.admin.AdminConsoleRepository;
import app.maltese.yuki.domain.admin.AdminCreditAccountSummary;
import app.maltese.yuki.domain.admin.AdminRunSummary;
import app.maltese.yuki.domain.admin.AdminRunTrace;
import app.maltese.yuki.domain.admin.AdminToolCallSummary;
import app.maltese.yuki.domain.admin.AdminUserSummary;
import app.maltese.yuki.domain.admin.AdminWebhookSummary;
import app.maltese.yuki.domain.assistant.AssistantTemplate;
import app.maltese.yuki.domain.assistant.AssistantTemplateUpdate;
import app.maltese.yuki.domain.assistant.NewAssistantTemplate;
import app.maltese.yuki.domain.audit.AuditEventRepository;
import app.maltese.yuki.domain.audit.NewAuditEvent;
import app.maltese.yuki.domain.billing.CreditLedgerEntry;
import app.maltese.yuki.domain.billing.CreditRepository;
import app.maltese.yuki.domain.catalog.ModelPrice;
import app.maltese.yuki.domain.catalog.ModelProvider;
import app.maltese.yuki.domain.catalog.NewProviderModel;
import app.maltese.yuki.domain.catalog.ProviderModel;
import app.maltese.yuki.domain.catalog.ProviderModelUpdate;
import app.maltese.yuki.domain.catalog.ProviderUpdate;
import app.maltese.yuki.domain.settings.SystemSettings;
import app.maltese.yuki.domain.settings.SystemSettingsRepository;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.RawJson;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class AdminConsoleService {

    private static final Logger log = LoggerFactory.getLogger(AdminConsoleService.class);

    private static final Set<String> VALID_USER_STATUSES = Set.of("active", "suspended");
    private static final Set<String> VALID_CREDIT_STATUSES = Set.of("active", "frozen");
    private static final Set<String> VALID_MODEL_TYPES = Set.of("chat", "embedding");
    private static final Set<String> VALID_EFFORTS = Set.of("off", "minimal", "low", "medium", "high", "xhigh");
    private static final Set<String> STRING_SETTING_KEYS = Set.of(
            "defaultModel", "reviewerModel", "compactModel", "embeddingModel");
    private static final Set<String> EFFORT_SETTING_KEYS = Set.of(
            "defaultReasoningEffort", "reviewerReasoningEffort", "compactReasoningEffort");

    public record ProviderTestResult(boolean ok, long latencyMs, String message, int modelsFound) {
    }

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
    private final SystemSettingsRepository systemSettingsRepository;
    private final CacheInvalidationPublisher invalidationPublisher;
    private final CredentialCipher cipher;
    private final ObjectMapper mapper;
    private final ProviderConnectivityTester connectivityTester;

    public AdminConsoleService(
            AdminConsoleRepository adminRepository,
            CreditRepository creditRepository,
            AuditEventRepository auditRepository,
            CachedAssistantTemplateRepository cachedTemplates,
            CachedModelCatalogRepository cachedCatalog,
            CacheInvalidationPublisher invalidationPublisher,
            CredentialCipher cipher,
            ObjectMapper mapper) {
        this(
                adminRepository, creditRepository, auditRepository,
                cachedTemplates, cachedCatalog, null,
                invalidationPublisher, cipher, mapper);
    }

    public AdminConsoleService(
            AdminConsoleRepository adminRepository,
            CreditRepository creditRepository,
            AuditEventRepository auditRepository,
            CachedAssistantTemplateRepository cachedTemplates,
            CachedModelCatalogRepository cachedCatalog,
            SystemSettingsRepository systemSettingsRepository,
            CacheInvalidationPublisher invalidationPublisher,
            CredentialCipher cipher,
            ObjectMapper mapper) {
        this.adminRepository = DomainPreconditions.requireNonNull(adminRepository, "adminRepository");
        this.creditRepository = creditRepository;
        this.auditRepository = auditRepository;
        this.cachedTemplates = cachedTemplates;
        this.cachedCatalog = cachedCatalog;
        this.systemSettingsRepository = systemSettingsRepository;
        this.invalidationPublisher = invalidationPublisher;
        this.cipher = cipher;
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
        this.connectivityTester = new ProviderConnectivityTester(cipher, this.mapper);
    }

    public List<AdminUserSummary> listUsers(String query, String status, int limit, int offset) {
        return adminRepository.listUsers(query, status, limit, offset);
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

    public List<AdminCreditAccountSummary> listCreditAccounts(String query, String status, int limit, int offset) {
        return adminRepository.listCreditAccounts(query, status, limit, offset);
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
        if (cachedTemplates == null) {
            return List.of();
        }
        return cachedTemplates.listAll().stream().map(this::toTemplateView).toList();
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
        if (cachedTemplates == null) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR, "assistant template store unavailable");
        }
        if (name == null || name.isBlank()) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "name must not be blank");
        }
        AssistantTemplate created = cachedTemplates.create(new NewAssistantTemplate(
                name.trim(),
                avatarUrl,
                bio,
                systemPrompt,
                defaultModelName,
                toRawJson(defaultModelConfig),
                toRawJson(defaultToolConfig),
                sortOrder,
                enabled));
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
        if (cachedTemplates == null) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR, "assistant template store unavailable");
        }
        AssistantTemplate updated = cachedTemplates.update(
                        templateId,
                        new AssistantTemplateUpdate(
                                name,
                                avatarUrl,
                                bio,
                                systemPrompt,
                                defaultModelName,
                                defaultModelConfig == null ? null : toRawJson(defaultModelConfig),
                                defaultToolConfig == null ? null : toRawJson(defaultToolConfig),
                                sortOrder,
                                enabled))
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "assistant template not found"));
        recordAdminAudit(adminId, null, "general", "admin.template.updated", "info",
                "assistant_template", updated.id().toString(), Map.of("name", updated.name()));
        return toTemplateView(updated);
    }

    public void deleteTemplate(UUID adminId, UUID templateId) {
        if (cachedTemplates == null || !cachedTemplates.delete(templateId)) {
            throw new ApiException(ErrorCode.NOT_FOUND, "assistant template not found");
        }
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

    public List<AdminWebhookSummary> listWebhooks(String query, int limit, int offset) {
        return adminRepository.listWebhooks(query, limit, offset);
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
        if (cachedCatalog == null) {
            return List.of();
        }
        return cachedCatalog.listPrices(modelName, limit);
    }

    public ModelProvider updateProvider(
            UUID adminId,
            UUID providerId,
            String name,
            String baseUrl,
            String apiKey,
            boolean clearApiKey,
            Integer weight,
            Integer priority,
            Boolean enabled,
            Integer rpmLimit,
            Long tpmLimit,
            JsonNode extraConfig,
            Boolean isDefault) {
        if (cachedCatalog == null) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR, "model catalog unavailable");
        }
        if (clearApiKey && apiKey != null && !apiKey.isBlank()) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "cannot set apiKey and clearApiKey together");
        }
        String encKey = null;
        String keyHint = null;
        String keyVersion = null;
        if (apiKey != null && !apiKey.isBlank()) {
            if (cipher == null) {
                throw new ApiException(ErrorCode.INTERNAL_ERROR, "credential cipher unavailable");
            }
            String trimmed = apiKey.trim();
            EncryptedSecret secret = cipher.encrypt(trimmed);
            encKey = secret.ciphertext();
            keyHint = SecretMasker.maskApiKey(trimmed);
            keyVersion = secret.keyVersion();
        }
        ModelProvider updated = cachedCatalog.updateProvider(
                        providerId,
                        new ProviderUpdate(
                                name, baseUrl, encKey, keyHint, keyVersion, clearApiKey,
                                weight, priority, enabled, rpmLimit, tpmLimit,
                                extraConfig == null ? null : toRawJson(extraConfig), isDefault))
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "provider not found"));
        recordAdminAudit(adminId, null, "general", "admin.provider.updated", "info",
                "provider", providerId.toString(), Map.of("name", updated.name(), "enabled", updated.enabled()));
        return updated;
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
        return updateProvider(
                adminId, providerId, name, baseUrl, apiKey, false,
                weight, priority, enabled, rpmLimit, tpmLimit, null, null);
    }

    public ProviderTestResult testProvider(UUID providerId) {
        if (cachedCatalog == null) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR, "model catalog unavailable");
        }
        ModelProvider provider = cachedCatalog.findProviderById(providerId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "provider not found"));
        return connectivityTester.test(provider);
    }

    public List<ProviderModel> listModels(UUID providerId, String modelType, Boolean enabledOnly) {
        if (cachedCatalog == null) {
            return List.of();
        }
        return cachedCatalog.listModels(providerId, modelType, enabledOnly);
    }

    public ProviderModel createModel(
            UUID adminId,
            UUID providerId,
            String modelId,
            String displayName,
            String modelType,
            int maxInputTokens,
            int maxOutputTokens,
            int embeddingDimensions,
            boolean supportsReasoning,
            boolean supportsVision,
            String defaultReasoningEffort,
            boolean isDefault,
            boolean enabled,
            int sortOrder) {
        return createModel(
                adminId, providerId, modelId, displayName, modelType,
                maxInputTokens, maxOutputTokens, embeddingDimensions,
                supportsReasoning, supportsVision, defaultReasoningEffort,
                isDefault, enabled, sortOrder, null);
    }

    public ProviderModel createModel(
            UUID adminId,
            UUID providerId,
            String modelId,
            String displayName,
            String modelType,
            int maxInputTokens,
            int maxOutputTokens,
            int embeddingDimensions,
            boolean supportsReasoning,
            boolean supportsVision,
            String defaultReasoningEffort,
            boolean isDefault,
            boolean enabled,
            int sortOrder,
            JsonNode metadataNode) {
        if (cachedCatalog == null) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR, "model catalog unavailable");
        }
        if (providerId == null || modelId == null || modelId.isBlank()) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "providerId and modelId are required");
        }
        String normType = (modelType == null || modelType.isBlank()) ? "chat" : modelType.trim().toLowerCase();
        if (!VALID_MODEL_TYPES.contains(normType)) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "modelType must be chat or embedding");
        }
        String normEffort = (defaultReasoningEffort == null || defaultReasoningEffort.isBlank())
                ? ("embedding".equals(normType) ? "off" : "medium")
                : defaultReasoningEffort.trim().toLowerCase();
        if (!VALID_EFFORTS.contains(normEffort)) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "invalid defaultReasoningEffort");
        }
        RawJson metadata = normalizeMetadataObject(metadataNode, true);
        ProviderModel created = cachedCatalog.createModel(new NewProviderModel(
                providerId, modelId.trim(), displayName, normType,
                Math.max(0, maxInputTokens),
                "embedding".equals(normType) ? 0 : Math.max(0, maxOutputTokens),
                "embedding".equals(normType) ? Math.max(0, embeddingDimensions) : 0,
                !"embedding".equals(normType) && supportsReasoning,
                !"embedding".equals(normType) && supportsVision,
                "embedding".equals(normType) ? "off" : normEffort,
                isDefault, enabled, sortOrder, metadata));
        recordAdminAudit(adminId, null, "general", "admin.model.created", "info",
                "provider_model", created.id().toString(),
                Map.of("modelId", created.modelId(), "modelType", created.modelType()));
        autoBindRoleDefaultsIfMissing(adminId, created);
        return created;
    }

    public ProviderModel updateModel(
            UUID adminId,
            UUID id,
            UUID providerId,
            String modelId,
            String displayName,
            String modelType,
            Integer maxInputTokens,
            Integer maxOutputTokens,
            Integer embeddingDimensions,
            Boolean supportsReasoning,
            Boolean supportsVision,
            String defaultReasoningEffort,
            Boolean isDefault,
            Boolean enabled,
            Integer sortOrder) {
        return updateModel(
                adminId, id, providerId, modelId, displayName, modelType,
                maxInputTokens, maxOutputTokens, embeddingDimensions,
                supportsReasoning, supportsVision, defaultReasoningEffort,
                isDefault, enabled, sortOrder, null);
    }

    public ProviderModel updateModel(
            UUID adminId,
            UUID id,
            UUID providerId,
            String modelId,
            String displayName,
            String modelType,
            Integer maxInputTokens,
            Integer maxOutputTokens,
            Integer embeddingDimensions,
            Boolean supportsReasoning,
            Boolean supportsVision,
            String defaultReasoningEffort,
            Boolean isDefault,
            Boolean enabled,
            Integer sortOrder,
            JsonNode metadataNode) {
        if (cachedCatalog == null) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR, "model catalog unavailable");
        }
        if (modelType != null && !modelType.isBlank() && !VALID_MODEL_TYPES.contains(modelType.trim().toLowerCase())) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "modelType must be chat or embedding");
        }
        if (defaultReasoningEffort != null && !defaultReasoningEffort.isBlank()
                && !VALID_EFFORTS.contains(defaultReasoningEffort.trim().toLowerCase())) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "invalid defaultReasoningEffort");
        }
        RawJson metadata = normalizeMetadataObject(metadataNode, false);
        ProviderModel updated = cachedCatalog.updateModel(
                        id,
                        new ProviderModelUpdate(
                                providerId, modelId, displayName,
                                modelType == null ? null : modelType.trim().toLowerCase(),
                                maxInputTokens, maxOutputTokens, embeddingDimensions,
                                supportsReasoning, supportsVision,
                                defaultReasoningEffort == null ? null : defaultReasoningEffort.trim().toLowerCase(),
                                isDefault, enabled, sortOrder, metadata))
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "model not found"));
        recordAdminAudit(adminId, null, "general", "admin.model.updated", "info",
                "provider_model", updated.id().toString(),
                Map.of("modelId", updated.modelId(), "enabled", updated.enabled()));
        autoBindRoleDefaultsIfMissing(adminId, updated);
        return updated;
    }

    private void autoBindRoleDefaultsIfMissing(UUID adminId, ProviderModel model) {
        if (systemSettingsRepository == null || cachedCatalog == null || model == null || !model.enabled()) {
            return;
        }
        try {
            SystemSettings current = systemSettingsRepository.load();
            List<ProviderModel> enabledSameType = cachedCatalog.listModels(null, model.modelType(), true);
            Set<String> enabledIds = new java.util.HashSet<>();
            enabledIds.add(model.modelId());
            for (ProviderModel m : enabledSameType) {
                if (m.enabled()) {
                    enabledIds.add(m.modelId());
                }
            }
            Map<String, String> updates = new LinkedHashMap<>();
            String encodedId = mapper.writeValueAsString(model.modelId());
            if ("chat".equals(model.modelType())) {
                if (model.isDefault() || current.defaultModel().isBlank() || !enabledIds.contains(current.defaultModel())) {
                    updates.put("defaultModel", encodedId);
                }
                if (current.reviewerModel().isBlank() || !enabledIds.contains(current.reviewerModel())) {
                    updates.put("reviewerModel", encodedId);
                }
                if (current.compactModel().isBlank() || !enabledIds.contains(current.compactModel())) {
                    updates.put("compactModel", encodedId);
                }
            } else if ("embedding".equals(model.modelType())) {
                if (model.isDefault() || current.embeddingModel().isBlank() || !enabledIds.contains(current.embeddingModel())) {
                    updates.put("embeddingModel", encodedId);
                }
            }
            if (!updates.isEmpty()) {
                systemSettingsRepository.upsert(updates, adminId);
            }
        } catch (RuntimeException ex) {
            log.warn("Failed to auto-bind default role slots for model {}: {}", model.modelId(), ex.getMessage());
        }
    }

    private RawJson normalizeMetadataObject(JsonNode metadataNode, boolean defaultEmpty) {
        if (metadataNode == null) {
            return defaultEmpty ? RawJson.EMPTY_OBJECT : null;
        }
        if (metadataNode.isNull()) {
            return RawJson.EMPTY_OBJECT;
        }
        if (!metadataNode.isObject()) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "metadata must be a JSON object");
        }
        return new RawJson(mapper.writeValueAsString(metadataNode));
    }

    public void deleteModel(UUID adminId, UUID id) {
        if (cachedCatalog == null || !cachedCatalog.deleteModel(id)) {
            throw new ApiException(ErrorCode.NOT_FOUND, "model not found");
        }
        recordAdminAudit(adminId, null, "general", "admin.model.deleted", "warn",
                "provider_model", id.toString(), Map.of());
    }

    public SystemSettings getSystemSettings() {
        return systemSettingsRepository == null ? SystemSettings.DEFAULTS : systemSettingsRepository.load();
    }

    public SystemSettings updateSystemSettings(UUID adminId, Map<String, Object> updates) {
        if (systemSettingsRepository == null) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR, "system settings store unavailable");
        }
        if (updates == null || updates.isEmpty()) {
            return systemSettingsRepository.load();
        }
        Map<String, String> encoded = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : updates.entrySet()) {
            String key = entry.getKey();
            Object value = entry.getValue();
            if (value == null) {
                continue;
            }
            if (STRING_SETTING_KEYS.contains(key)) {
                String s = value.toString().trim();
                if (s.isEmpty()) {
                    throw new ApiException(ErrorCode.VALIDATION_ERROR, key + " must not be blank");
                }
                encoded.put(key, mapper.writeValueAsString(s));
            } else if (EFFORT_SETTING_KEYS.contains(key)) {
                String s = value.toString().trim().toLowerCase();
                if (!VALID_EFFORTS.contains(s)) {
                    throw new ApiException(ErrorCode.VALIDATION_ERROR, "invalid reasoning effort for " + key);
                }
                encoded.put(key, mapper.writeValueAsString(s));
            } else if ("maxInputTokens".equals(key)) {
                int v = toInt(value, key);
                if (v < 1 || v > 2_000_000) {
                    throw new ApiException(ErrorCode.VALIDATION_ERROR, "maxInputTokens out of range");
                }
                encoded.put(key, Integer.toString(v));
            } else if ("maxOutputTokens".equals(key)) {
                int v = toInt(value, key);
                if (v < 1 || v > 256_000) {
                    throw new ApiException(ErrorCode.VALIDATION_ERROR, "maxOutputTokens out of range");
                }
                encoded.put(key, Integer.toString(v));
            } else if ("compactRatio".equals(key)) {
                double v = toDouble(value, key);
                if (v < 0.01 || v > 0.95) {
                    throw new ApiException(ErrorCode.VALIDATION_ERROR, "compactRatio must be between 0.01 and 0.95");
                }
                encoded.put(key, Double.toString(v));
            } else if ("softStepWarn".equals(key) || "hardStepGrace".equals(key)) {
                int v = toInt(value, key);
                if (v < 1 || v > 10_000) {
                    throw new ApiException(ErrorCode.VALIDATION_ERROR, key + " must be >= 1");
                }
                encoded.put(key, Integer.toString(v));
            } else if ("coalesceMs".equals(key)) {
                int v = toInt(value, key);
                if (v < 0 || v > 60_000) {
                    throw new ApiException(ErrorCode.VALIDATION_ERROR, "coalesceMs must be between 0 and 60000");
                }
                encoded.put(key, Integer.toString(v));
            }
        }
        SystemSettings updated = systemSettingsRepository.upsert(encoded, adminId);
        recordAdminAudit(adminId, null, "general", "admin.settings.updated", "info",
                "system_settings", "global", Map.of("keys", encoded.keySet()));
        return updated;
    }

    private static int toInt(Object value, String key) {
        if (value instanceof Number n) {
            return n.intValue();
        }
        try {
            return Integer.parseInt(value.toString().trim());
        } catch (NumberFormatException ex) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, key + " must be an integer");
        }
    }

    private static double toDouble(Object value, String key) {
        if (value instanceof Number n) {
            return n.doubleValue();
        }
        try {
            return Double.parseDouble(value.toString().trim());
        } catch (NumberFormatException ex) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, key + " must be a number");
        }
    }

    public void deleteProvider(UUID adminId, UUID providerId) {
        if (cachedCatalog == null || !cachedCatalog.deleteProvider(providerId)) {
            throw new ApiException(ErrorCode.NOT_FOUND, "provider not found");
        }
        recordAdminAudit(adminId, null, "general", "admin.provider.deleted", "high",
                "provider", providerId.toString(), Map.of());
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
                    UuidV7.next(),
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
        } catch (RuntimeException ex) {
            log.warn("Failed to record admin audit event action={}: {}", action, ex.getMessage());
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

    private RawJson toRawJson(JsonNode node) {
        if (node == null || node.isNull()) {
            return RawJson.EMPTY_OBJECT;
        }
        return new RawJson(mapper.writeValueAsString(node));
    }

    private JsonNode parseJson(RawJson obj) {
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
