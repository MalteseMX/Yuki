package app.maltese.yuki.api.catalog;

import app.maltese.yuki.api.admin.AdminConsoleService;
import app.maltese.yuki.common.crypto.CredentialCipher;
import app.maltese.yuki.common.crypto.EncryptedSecret;
import app.maltese.yuki.common.crypto.SecretMasker;
import app.maltese.yuki.common.id.UuidV7;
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
                ? ("search".equals(category) ? "tavily" : "openai_responses")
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
