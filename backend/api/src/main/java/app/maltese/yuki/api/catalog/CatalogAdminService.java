package app.maltese.yuki.api.catalog;

import app.maltese.yuki.api.admin.AdminConsoleService;
import app.maltese.yuki.api.error.ApiException;
import app.maltese.yuki.api.error.ErrorCode;
import app.maltese.yuki.common.crypto.CredentialCipher;
import app.maltese.yuki.common.crypto.EncryptedSecret;
import app.maltese.yuki.common.crypto.SecretMasker;
import app.maltese.yuki.common.id.UuidV7;
import app.maltese.yuki.common.net.OutboundUrlGuard;
import app.maltese.yuki.domain.audit.AuditEventRepository;
import app.maltese.yuki.domain.audit.NewAuditEvent;
import app.maltese.yuki.domain.catalog.ModelCatalogRepository;
import app.maltese.yuki.domain.catalog.ModelPrice;
import app.maltese.yuki.domain.catalog.ModelProvider;
import app.maltese.yuki.domain.catalog.NewModelPrice;
import app.maltese.yuki.domain.catalog.NewModelProvider;
import app.maltese.yuki.domain.catalog.ProviderModel;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.RawJson;
import app.maltese.yuki.execution.browser.CatalogBrowserConfigSupplier;
import app.maltese.yuki.execution.browser.E2bBrowserTemplateSpec;
import app.maltese.yuki.execution.browser.E2bHttpClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Application service unifying provider, model, and pricing administration with credential
 * encryption, cache invalidation, and mandatory admin audit logging.
 */
public final class CatalogAdminService {

    private static final Logger log = LoggerFactory.getLogger(CatalogAdminService.class);

    private final ModelCatalogRepository catalog;
    private final CredentialCipher cipher;
    private final AdminConsoleService adminConsoleService;
    private final AuditEventRepository auditEventRepository;
    private final ObjectMapper mapper;

    public CatalogAdminService(
            ModelCatalogRepository catalog,
            CredentialCipher cipher,
            AdminConsoleService adminConsoleService,
            AuditEventRepository auditEventRepository,
            ObjectMapper mapper) {
        this.catalog = DomainPreconditions.requireNonNull(catalog, "catalog");
        this.cipher = DomainPreconditions.requireNonNull(cipher, "cipher");
        this.adminConsoleService = DomainPreconditions.requireNonNull(adminConsoleService, "adminConsoleService");
        this.auditEventRepository = auditEventRepository;
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
    }

    public List<ProviderAdminController.PublicModelView> listPublicModels(String modelType) {
        return catalog.listModels(null, modelType, true).stream()
                .map(ProviderAdminController.PublicModelView::from)
                .toList();
    }

    public List<ProviderAdminController.ProviderView> listProviders(String category) {
        List<ModelProvider> providers = (category == null || category.isBlank())
                ? catalog.listAllProviders()
                : catalog.listAllProvidersByCategory(category);
        Map<UUID, Integer> counts = new HashMap<>();
        for (ProviderModel model : catalog.listModels(null, null, false)) {
            counts.merge(model.providerId(), 1, Integer::sum);
        }
        return providers.stream()
                .map(p -> ProviderAdminController.ProviderView.from(p, counts.getOrDefault(p.id(), 0), mapper))
                .toList();
    }

    public ProviderAdminController.ProviderView createProvider(
            UUID adminId,
            ProviderAdminController.CreateProviderRequest body) {
        String category = (body.category() == null || body.category().isBlank())
                ? "llm"
                : body.category().trim().toLowerCase(Locale.ROOT);
        String protocol = (body.protocol() == null || body.protocol().isBlank())
                ? ("search".equals(category) ? "tavily" : ("sandbox".equals(category) ? "e2b" : "openai_responses"))
                : body.protocol().trim().toLowerCase(Locale.ROOT);

        String apiKeyEnc = "";
        String apiKeyHint = "";
        String keyVersion = "v1";
        if (body.apiKey() != null && !body.apiKey().isBlank()) {
            String trimmed = body.apiKey().trim();
            EncryptedSecret secret = cipher.encrypt(trimmed);
            apiKeyEnc = secret.ciphertext();
            apiKeyHint = SecretMasker.maskApiKey(trimmed);
            keyVersion = secret.keyVersion();
        }
        JsonNode extraNode = body.extraConfig();
        RawJson extra = extraNode == null || extraNode.isNull()
                ? RawJson.EMPTY_OBJECT
                : new RawJson(mapper.writeValueAsString(extraNode));

        ModelProvider created = catalog.createProvider(new NewModelProvider(
                body.name(),
                category,
                protocol,
                body.baseUrl(),
                apiKeyEnc,
                apiKeyHint,
                keyVersion,
                body.weight() <= 0 ? 100 : body.weight(),
                body.priority(),
                body.enabled(),
                body.rpmLimit(),
                body.tpmLimit(),
                extra,
                Boolean.TRUE.equals(body.isDefault())));

        recordAdminAudit(adminId, "provider_create", "model_provider", created.id().toString(),
                Map.of("name", created.name(), "category", created.category(), "protocol", created.protocol()));
        return ProviderAdminController.ProviderView.from(created, 0, mapper);
    }

    public ProviderAdminController.ProviderView toggleProvider(UUID adminId, UUID providerId, boolean enabled) {
        ModelProvider updated = catalog.updateProviderEnabled(providerId, enabled);
        recordAdminAudit(adminId, "provider_toggle", "model_provider", providerId.toString(),
                Map.of("enabled", enabled));
        int modelCount = catalog.listModels(providerId, null, false).size();
        return ProviderAdminController.ProviderView.from(updated, modelCount, mapper);
    }

    public ProviderAdminController.ProviderView updateProvider(
            UUID adminId,
            UUID providerId,
            ProviderAdminController.UpdateProviderRequest body) {
        ModelProvider updated = adminConsoleService.updateProvider(
                adminId, providerId,
                body == null ? null : body.name(),
                body == null ? null : body.baseUrl(),
                body == null ? null : body.apiKey(),
                body != null && Boolean.TRUE.equals(body.clearApiKey()),
                body == null ? null : body.weight(),
                body == null ? null : body.priority(),
                body == null ? null : body.enabled(),
                body == null ? null : body.rpmLimit(),
                body == null ? null : body.tpmLimit(),
                body == null ? null : body.extraConfig(),
                body == null ? null : body.isDefault());
        int modelCount = catalog.listModels(providerId, null, false).size();
        return ProviderAdminController.ProviderView.from(updated, modelCount, mapper);
    }

    public AdminConsoleService.ProviderTestResult testProvider(UUID providerId) {
        return adminConsoleService.testProvider(providerId);
    }

    public void deleteProvider(UUID adminId, UUID providerId) {
        adminConsoleService.deleteProvider(adminId, providerId);
    }

    public ProviderAdminController.SandboxTemplateStatusView checkSandboxTemplate(UUID providerId) {
        ResolvedE2bProvider resolved = resolveE2bProvider(providerId);
        try {
            E2bHttpClient.TemplateStatus tpl = resolved.client().getTemplate(resolved.templateId());
            return new ProviderAdminController.SandboxTemplateStatusView(
                    tpl.exists(),
                    tpl.templateId(),
                    tpl.buildId(),
                    tpl.buildStatus(),
                    tpl.cpuCount() > 0 ? tpl.cpuCount() : resolved.cpuCount(),
                    tpl.memoryMb() > 0 ? tpl.memoryMb() : resolved.memoryMb(),
                    tpl.updatedAt(),
                    resolved.sourceImage(),
                    resolved.daemonDownloadUrl(),
                    tpl.message());
        } catch (IllegalStateException ex) {
            throw mapE2bError(ex);
        }
    }

    public ProviderAdminController.SandboxTemplateBuildRefView buildSandboxTemplate(
            UUID adminId,
            UUID providerId,
            ProviderAdminController.BuildSandboxTemplateRequest body) {
        ResolvedE2bProvider resolved = resolveE2bProvider(providerId);
        boolean force = body != null && Boolean.TRUE.equals(body.force());
        E2bHttpClient.RegistryCredentials registry = (body != null
                && body.registryUsername() != null && !body.registryUsername().isBlank()
                && body.registryPassword() != null && !body.registryPassword().isBlank())
                ? new E2bHttpClient.RegistryCredentials(body.registryUsername().trim(), body.registryPassword().trim())
                : null;

        E2bBrowserTemplateSpec.BuildDefinition def;
        try {
            def = E2bBrowserTemplateSpec.buildDefinition(resolved.sourceImage(), resolved.daemonDownloadUrl());
        } catch (IllegalArgumentException ex) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, ex.getMessage());
        }

        try {
            E2bHttpClient.TemplateBuildRef created = resolved.client().createTemplateBuild(
                    resolved.templateId(), resolved.cpuCount(), resolved.memoryMb());
            resolved.client().startTemplateBuild(
                    created.templateId(),
                    created.buildId(),
                    def.fromImage(),
                    registry,
                    def.steps(),
                    def.startCmd(),
                    def.readyCmd(),
                    force);
            recordAdminAudit(adminId, "sandbox_template_build", "model_provider", providerId.toString(),
                    Map.of(
                            "templateId", created.templateId(),
                            "buildId", created.buildId(),
                            "fromImage", def.fromImage(),
                            "force", force));
            return new ProviderAdminController.SandboxTemplateBuildRefView(
                    created.templateId(),
                    created.buildId(),
                    "building",
                    def.fromImage(),
                    !resolved.sourceImage().isBlank());
        } catch (IllegalStateException ex) {
            throw mapE2bError(ex);
        }
    }

    public E2bHttpClient.TemplateBuildStatus getSandboxTemplateBuildStatus(
            UUID providerId,
            String templateId,
            String buildId) {
        ResolvedE2bProvider resolved = resolveE2bProvider(providerId);
        String effectiveTemplateId = (templateId == null || templateId.isBlank())
                ? resolved.templateId()
                : templateId.trim();
        if (buildId == null || buildId.isBlank()) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "buildId is required");
        }
        try {
            return resolved.client().getTemplateBuildStatus(effectiveTemplateId, buildId.trim());
        } catch (IllegalStateException ex) {
            throw mapE2bError(ex);
        }
    }

    private record ResolvedE2bProvider(
            ModelProvider provider,
            E2bHttpClient client,
            String templateId,
            String sandboxDomain,
            int cpuCount,
            int memoryMb,
            String sourceImage,
            String daemonDownloadUrl
    ) {
    }

    private ResolvedE2bProvider resolveE2bProvider(UUID providerId) {
        ModelProvider provider = catalog.findProviderById(providerId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "provider not found"));
        if (!"sandbox".equalsIgnoreCase(provider.category()) || !"e2b".equalsIgnoreCase(provider.protocol())) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "provider is not an E2B sandbox provider");
        }
        if (!provider.hasApiKey()) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "E2B API key is not configured");
        }
        try {
            OutboundUrlGuard.validateHttpUri(provider.baseUrl(), true);
        } catch (IllegalArgumentException ex) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, ex.getMessage());
        }
        String rawKey;
        try {
            rawKey = cipher.decrypt(new EncryptedSecret(provider.apiKeyEnc(), provider.keyVersion()));
        } catch (RuntimeException ex) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR, "Failed to decrypt E2B API key");
        }

        String templateId = CatalogBrowserConfigSupplier.DEFAULT_E2B_TEMPLATE_ID;
        String sandboxDomain = CatalogBrowserConfigSupplier.DEFAULT_E2B_SANDBOX_DOMAIN;
        int cpuCount = E2bBrowserTemplateSpec.DEFAULT_CPU_COUNT;
        int memoryMb = E2bBrowserTemplateSpec.DEFAULT_MEMORY_MB;
        String sourceImage = "";
        String daemonDownloadUrl = E2bBrowserTemplateSpec.DEFAULT_DAEMON_DOWNLOAD_URL;

        try {
            JsonNode extra = mapper.readTree(provider.extraConfig() == null ? "{}" : provider.extraConfig().raw());
            if (extra != null && extra.isObject()) {
                String t = textField(extra, "templateId");
                if (!t.isBlank()) {
                    templateId = t;
                }
                String d = textField(extra, "sandboxDomain");
                if (!d.isBlank()) {
                    sandboxDomain = d;
                }
                if (extra.has("cpuCount") && extra.get("cpuCount").isNumber()) {
                    cpuCount = Math.max(1, Math.min(16, extra.get("cpuCount").asInt()));
                }
                if (extra.has("memoryMB") && extra.get("memoryMB").isNumber()) {
                    memoryMb = Math.max(512, Math.min(32_768, extra.get("memoryMB").asInt()));
                }
                sourceImage = textField(extra, "sourceImage");
                String dl = textField(extra, "daemonDownloadUrl");
                if (!dl.isBlank()) {
                    daemonDownloadUrl = dl;
                }
            }
        } catch (RuntimeException ex) {
            log.warn("Failed to parse extraConfig for sandbox provider {}: {}", provider.id(), ex.getMessage());
        }

        E2bHttpClient client = new E2bHttpClient(provider.baseUrl(), rawKey, sandboxDomain, null, mapper);
        return new ResolvedE2bProvider(
                provider, client, templateId, sandboxDomain, cpuCount, memoryMb, sourceImage, daemonDownloadUrl);
    }

    private static ApiException mapE2bError(IllegalStateException ex) {
        String msg = ex.getMessage() == null ? "E2B request failed" : ex.getMessage();
        if (msg.contains("HTTP 409")) {
            return new ApiException(ErrorCode.CONFLICT, msg);
        }
        if (msg.contains("HTTP 401") || msg.contains("HTTP 403") || msg.contains("HTTP 400")) {
            return new ApiException(ErrorCode.VALIDATION_ERROR, msg);
        }
        return new ApiException(ErrorCode.INTERNAL_ERROR, msg);
    }

    private static String textField(JsonNode obj, String key) {
        JsonNode node = obj.get(key);
        return (node != null && node.isString()) ? node.asString().trim() : "";
    }

    public List<ProviderAdminController.ModelView> listModels(UUID providerId, String modelType) {
        return adminConsoleService.listModels(providerId, modelType, false).stream()
                .map(m -> ProviderAdminController.ModelView.from(m, mapper))
                .toList();
    }

    public ProviderAdminController.ModelView createModel(UUID adminId, ProviderAdminController.UpsertModelRequest body) {
        ProviderModel created = adminConsoleService.createModel(
                adminId,
                body == null ? null : body.providerId(),
                body == null ? null : body.modelId(),
                body == null ? null : body.displayName(),
                body == null ? "chat" : body.modelType(),
                body == null || body.maxInputTokens() == null ? 272_000 : body.maxInputTokens(),
                body == null || body.maxOutputTokens() == null ? 128_000 : body.maxOutputTokens(),
                body == null || body.embeddingDimensions() == null ? 1536 : body.embeddingDimensions(),
                body == null || body.supportsReasoning() == null || body.supportsReasoning(),
                body == null || body.supportsVision() == null || body.supportsVision(),
                body == null ? "medium" : body.defaultReasoningEffort(),
                body != null && Boolean.TRUE.equals(body.isDefault()),
                body == null || body.enabled() == null || body.enabled(),
                body == null || body.sortOrder() == null ? 50 : body.sortOrder(),
                body == null ? null : body.metadata());
        return ProviderAdminController.ModelView.from(created, mapper);
    }

    public ProviderAdminController.ModelView updateModel(UUID adminId, UUID id, ProviderAdminController.UpsertModelRequest body) {
        ProviderModel updated = adminConsoleService.updateModel(
                adminId,
                id,
                body == null ? null : body.providerId(),
                body == null ? null : body.modelId(),
                body == null ? null : body.displayName(),
                body == null ? null : body.modelType(),
                body == null ? null : body.maxInputTokens(),
                body == null ? null : body.maxOutputTokens(),
                body == null ? null : body.embeddingDimensions(),
                body == null ? null : body.supportsReasoning(),
                body == null ? null : body.supportsVision(),
                body == null ? null : body.defaultReasoningEffort(),
                body == null ? null : body.isDefault(),
                body == null ? null : body.enabled(),
                body == null ? null : body.sortOrder(),
                body == null ? null : body.metadata());
        return ProviderAdminController.ModelView.from(updated, mapper);
    }

    public void deleteModel(UUID adminId, UUID id) {
        adminConsoleService.deleteModel(adminId, id);
    }

    public List<ModelPrice> listModelPrices(String modelName, int limit) {
        return adminConsoleService.listModelPrices(modelName, limit);
    }

    public ModelPrice createPrice(UUID adminId, ProviderAdminController.CreatePriceRequest body) {
        ModelPrice created = catalog.createPrice(new NewModelPrice(
                body.modelName(),
                body.inputMicrosPer1M(),
                body.cachedInputMicrosPer1M(),
                body.outputMicrosPer1M(),
                body.effectiveFrom()));
        recordAdminAudit(adminId, "price_create", "model_price", created.id().toString(),
                Map.of(
                        "modelName", created.modelName(),
                        "inputMicrosPer1M", created.inputMicrosPer1M(),
                        "cachedInputMicrosPer1M", created.cachedInputMicrosPer1M(),
                        "outputMicrosPer1M", created.outputMicrosPer1M()));
        return created;
    }

    private void recordAdminAudit(
            UUID adminId, String action, String resourceType, String resourceId, Map<String, Object> metadata) {
        if (auditEventRepository == null) {
            return;
        }
        try {
            auditEventRepository.record(new NewAuditEvent(
                    UuidV7.next(),
                    null,
                    "admin",
                    adminId == null ? "" : adminId.toString(),
                    "admin_catalog",
                    action,
                    "medium",
                    "success",
                    resourceType,
                    resourceId,
                    mapper.writeValueAsString(metadata)));
        } catch (RuntimeException ex) {
            log.warn("Failed to record admin catalog audit action={} resourceId={}: {}",
                    action, resourceId, ex.getMessage());
        }
    }
}
