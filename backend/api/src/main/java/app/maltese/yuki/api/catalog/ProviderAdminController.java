package app.maltese.yuki.api.catalog;

import app.maltese.yuki.api.admin.AdminConsoleService;
import app.maltese.yuki.api.auth.AccessLevel;
import app.maltese.yuki.api.auth.AuthPrincipal;
import app.maltese.yuki.api.auth.RequireAuth;
import app.maltese.yuki.common.crypto.CredentialCipher;
import app.maltese.yuki.common.crypto.EncryptedSecret;
import app.maltese.yuki.common.crypto.TotpCodec;
import app.maltese.yuki.domain.catalog.ModelCatalogRepository;
import app.maltese.yuki.domain.catalog.ModelPrice;
import app.maltese.yuki.domain.catalog.ModelProvider;
import app.maltese.yuki.domain.catalog.NewModelPrice;
import app.maltese.yuki.domain.catalog.NewModelProvider;
import app.maltese.yuki.domain.catalog.ProviderModel;
import app.maltese.yuki.domain.shared.JsonObject;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
public final class ProviderAdminController {

    private final ModelCatalogRepository catalog;
    private final CredentialCipher cipher;
    private final AdminConsoleService adminConsoleService;
    private final ObjectMapper mapper;

    public ProviderAdminController(
            ModelCatalogRepository catalog,
            CredentialCipher cipher,
            ObjectProvider<AdminConsoleService> adminConsoleServiceProvider,
            ObjectProvider<ObjectMapper> mapperProvider) {
        this.catalog = catalog;
        this.cipher = cipher;
        this.adminConsoleService = adminConsoleServiceProvider == null ? null : adminConsoleServiceProvider.getIfAvailable();
        this.mapper = mapperProvider == null || mapperProvider.getIfAvailable() == null
                ? new ObjectMapper()
                : mapperProvider.getIfAvailable();
    }

    public record UpdateProviderRequest(
            String name,
            String baseUrl,
            String apiKey,
            Boolean clearApiKey,
            Integer weight,
            Integer priority,
            Boolean enabled,
            Integer rpmLimit,
            Long tpmLimit,
            JsonNode extraConfig,
            Boolean isDefault
    ) {
    }

    public record CreateProviderRequest(
            @NotBlank String name,
            String category,
            String protocol,
            @NotBlank String baseUrl,
            String apiKey,
            int weight,
            int priority,
            boolean enabled,
            @Min(0) int rpmLimit,
            @Min(0) long tpmLimit,
            JsonNode extraConfig,
            Boolean isDefault
    ) {
    }

    public record ToggleProviderRequest(boolean enabled) {
    }

    public record UpsertModelRequest(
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
            Integer sortOrder
    ) {
    }

    public record CreatePriceRequest(
            @NotBlank String modelName,
            @Min(0) long inputMicrosPer1M,
            @Min(0) long cachedInputMicrosPer1M,
            @Min(0) long outputMicrosPer1M,
            Instant effectiveFrom
    ) {
    }

    public record ProviderView(
            UUID id,
            String name,
            String category,
            String protocol,
            String baseUrl,
            boolean hasApiKey,
            String apiKeyHint,
            int weight,
            int priority,
            boolean enabled,
            int rpmLimit,
            long tpmLimit,
            JsonNode extraConfig,
            boolean isDefault,
            int modelCount,
            Instant updatedAt
    ) {
        static ProviderView from(ModelProvider p, int modelCount, ObjectMapper mapper) {
            JsonNode extra;
            try {
                extra = mapper.readTree(p.extraConfig() == null ? "{}" : p.extraConfig().raw());
            } catch (Exception ex) {
                extra = mapper.createObjectNode();
            }
            return new ProviderView(
                    p.id(), p.name(), p.category(), p.protocol(), p.baseUrl(),
                    p.hasApiKey(), p.apiKeyHint(), p.weight(), p.priority(),
                    p.enabled(), p.rpmLimit(), p.tpmLimit(), extra, p.isDefault(),
                    modelCount, p.updatedAt());
        }
    }

    @GetMapping("/models")
    @RequireAuth(AccessLevel.USER)
    public Map<String, List<ProviderModel>> listPublicModels(
            @RequestParam(value = "modelType", defaultValue = "chat") String modelType) {
        return Map.of("items", catalog.listModels(null, modelType, true));
    }

    @GetMapping("/admin/providers")
    @RequireAuth(AccessLevel.ADMIN_READ)
    public Map<String, List<ProviderView>> listProviders(
            @RequestParam(value = "category", required = false) String category) {
        List<ModelProvider> providers = (category == null || category.isBlank())
                ? catalog.listAllProviders()
                : catalog.listAllProvidersByCategory(category);
        Map<UUID, Integer> counts = new HashMap<>();
        for (ProviderModel m : catalog.listModels(null, null, false)) {
            counts.merge(m.providerId(), 1, Integer::sum);
        }
        List<ProviderView> views = providers.stream()
                .map(p -> ProviderView.from(p, counts.getOrDefault(p.id(), 0), mapper))
                .toList();
        return Map.of("items", views);
    }

    @PostMapping("/admin/providers")
    @RequireAuth(AccessLevel.ADMIN_WRITE)
    public ProviderView createProvider(@Valid @RequestBody CreateProviderRequest body) {
        String cat = (body.category() == null || body.category().isBlank()) ? "llm" : body.category().trim().toLowerCase();
        String proto = (body.protocol() == null || body.protocol().isBlank())
                ? ("search".equals(cat) ? "tavily" : "openai_responses")
                : body.protocol().trim().toLowerCase();
        String apiKeyEnc = "";
        String apiKeyHint = "";
        String keyVersion = "v1";
        if (body.apiKey() != null && !body.apiKey().isBlank()) {
            String trimmed = body.apiKey().trim();
            EncryptedSecret secret = cipher.encrypt(trimmed);
            apiKeyEnc = secret.ciphertext();
            apiKeyHint = TotpCodec.maskApiKey(trimmed);
            keyVersion = secret.keyVersion();
        }
        JsonObject extra = body.extraConfig() == null || body.extraConfig().isNull()
                ? JsonObject.EMPTY_OBJECT
                : new JsonObject(mapper.writeValueAsString(body.extraConfig()));
        ModelProvider created = catalog.createProvider(new NewModelProvider(
                body.name(),
                cat,
                proto,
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
        return ProviderView.from(created, 0, mapper);
    }

    @PatchMapping("/admin/providers/{providerId}/enabled")
    @RequireAuth(AccessLevel.ADMIN_WRITE)
    public ProviderView toggleProvider(
            @PathVariable UUID providerId,
            @RequestBody ToggleProviderRequest body) {
        ModelProvider updated = catalog.updateProviderEnabled(providerId, body.enabled());
        return ProviderView.from(updated, catalog.listModels(providerId, null, false).size(), mapper);
    }

    @PatchMapping("/admin/providers/{providerId}")
    @RequireAuth(AccessLevel.ADMIN_WRITE)
    public ProviderView updateProvider(
            AuthPrincipal admin,
            @PathVariable UUID providerId,
            @RequestBody UpdateProviderRequest body) {
        ModelProvider updated = adminConsoleService.updateProvider(
                admin.subjectId(), providerId,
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
        return ProviderView.from(updated, catalog.listModels(providerId, null, false).size(), mapper);
    }

    @PostMapping("/admin/providers/{providerId}/test")
    @RequireAuth(AccessLevel.ADMIN_WRITE)
    public AdminConsoleService.ProviderTestResult testProvider(@PathVariable UUID providerId) {
        return adminConsoleService.testProvider(providerId);
    }

    @DeleteMapping("/admin/providers/{providerId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @RequireAuth(AccessLevel.ADMIN_WRITE)
    public void deleteProvider(AuthPrincipal admin, @PathVariable UUID providerId) {
        adminConsoleService.deleteProvider(admin.subjectId(), providerId);
    }

    @GetMapping("/admin/models")
    @RequireAuth(AccessLevel.ADMIN_READ)
    public Map<String, List<ProviderModel>> listModels(
            @RequestParam(value = "providerId", required = false) UUID providerId,
            @RequestParam(value = "modelType", required = false) String modelType) {
        return Map.of("items", adminConsoleService.listModels(providerId, modelType, false));
    }

    @PostMapping("/admin/models")
    @ResponseStatus(HttpStatus.CREATED)
    @RequireAuth(AccessLevel.ADMIN_WRITE)
    public ProviderModel createModel(
            AuthPrincipal admin,
            @RequestBody UpsertModelRequest body) {
        return adminConsoleService.createModel(
                admin.subjectId(),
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
                body == null || body.sortOrder() == null ? 50 : body.sortOrder());
    }

    @PatchMapping("/admin/models/{id}")
    @RequireAuth(AccessLevel.ADMIN_WRITE)
    public ProviderModel updateModel(
            AuthPrincipal admin,
            @PathVariable UUID id,
            @RequestBody UpsertModelRequest body) {
        return adminConsoleService.updateModel(
                admin.subjectId(),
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
                body == null ? null : body.sortOrder());
    }

    @DeleteMapping("/admin/models/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @RequireAuth(AccessLevel.ADMIN_WRITE)
    public void deleteModel(AuthPrincipal admin, @PathVariable UUID id) {
        adminConsoleService.deleteModel(admin.subjectId(), id);
    }

    @GetMapping("/admin/prices")
    @RequireAuth(AccessLevel.ADMIN_READ)
    public Map<String, List<ModelPrice>> listPrices(
            @RequestParam(value = "modelName", required = false) String modelName,
            @RequestParam(value = "limit", defaultValue = "100") int limit) {
        List<ModelPrice> items = adminConsoleService == null
                ? List.of()
                : adminConsoleService.listModelPrices(modelName, limit);
        return Map.of("items", items);
    }

    @PostMapping("/admin/prices")
    @RequireAuth(AccessLevel.ADMIN_WRITE)
    public ModelPrice createPrice(@Valid @RequestBody CreatePriceRequest body) {
        return catalog.createPrice(new NewModelPrice(
                body.modelName(),
                body.inputMicrosPer1M(),
                body.cachedInputMicrosPer1M(),
                body.outputMicrosPer1M(),
                body.effectiveFrom()));
    }
}
