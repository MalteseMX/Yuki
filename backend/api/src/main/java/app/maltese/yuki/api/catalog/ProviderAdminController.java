package app.maltese.yuki.api.catalog;

import app.maltese.yuki.api.admin.AdminConsoleService;
import app.maltese.yuki.api.auth.AccessLevel;
import app.maltese.yuki.api.auth.AuthPrincipal;
import app.maltese.yuki.api.auth.RequireAuth;
import app.maltese.yuki.domain.catalog.ModelPrice;
import app.maltese.yuki.domain.catalog.ModelProvider;
import app.maltese.yuki.domain.catalog.ProviderModel;
import app.maltese.yuki.execution.browser.E2bHttpClient;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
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
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
public final class ProviderAdminController {

    private final CatalogAdminService catalogAdminService;

    public ProviderAdminController(CatalogAdminService catalogAdminService) {
        this.catalogAdminService = catalogAdminService;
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
            Integer sortOrder,
            JsonNode metadata
    ) {
    }

    public record ModelView(
            UUID id,
            UUID providerId,
            String providerName,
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
            JsonNode metadata,
            Instant createdAt,
            Instant updatedAt
    ) {
        static ModelView from(ProviderModel m, ObjectMapper mapper) {
            JsonNode meta;
            try {
                meta = mapper.readTree(m.metadata() == null ? "{}" : m.metadata().raw());
            } catch (Exception ex) {
                meta = mapper.createObjectNode();
            }
            return new ModelView(
                    m.id(), m.providerId(), m.providerName(), m.modelId(), m.displayName(),
                    m.modelType(), m.maxInputTokens(), m.maxOutputTokens(), m.embeddingDimensions(),
                    m.supportsReasoning(), m.supportsVision(), m.defaultReasoningEffort(),
                    m.isDefault(), m.enabled(), m.sortOrder(), meta, m.createdAt(), m.updatedAt());
        }
    }

    public record PublicModelView(
            UUID id,
            UUID providerId,
            String providerName,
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
            Instant createdAt,
            Instant updatedAt
    ) {
        static PublicModelView from(ProviderModel m) {
            return new PublicModelView(
                    m.id(), m.providerId(), m.providerName(), m.modelId(), m.displayName(),
                    m.modelType(), m.maxInputTokens(), m.maxOutputTokens(), m.embeddingDimensions(),
                    m.supportsReasoning(), m.supportsVision(), m.defaultReasoningEffort(),
                    m.isDefault(), m.enabled(), m.sortOrder(), m.createdAt(), m.updatedAt());
        }
    }

    public record BuildSandboxTemplateRequest(
            Boolean force,
            String registryUsername,
            String registryPassword
    ) {
    }

    public record SandboxTemplateStatusView(
            boolean exists,
            String templateId,
            String buildId,
            String buildStatus,
            int cpuCount,
            int memoryMb,
            String updatedAt,
            String sourceImage,
            String daemonDownloadUrl,
            String message
    ) {
    }

    public record SandboxTemplateBuildRefView(
            String templateId,
            String buildId,
            String status,
            String fromImage,
            boolean usedCustomImage
    ) {
    }

    public record UpstreamModelView(
            String modelId,
            String displayName,
            String modelType,
            int maxInputTokens,
            int maxOutputTokens,
            boolean supportsReasoning,
            boolean supportsVision,
            Double inputUsdPer1M,
            Double cachedInputUsdPer1M,
            Double outputUsdPer1M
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
    public Map<String, List<PublicModelView>> listPublicModels(
            @RequestParam(value = "modelType", defaultValue = "chat") String modelType) {
        return Map.of("items", catalogAdminService.listPublicModels(modelType));
    }

    @GetMapping("/admin/providers")
    @RequireAuth(AccessLevel.ADMIN_READ)
    public Map<String, List<ProviderView>> listProviders(
            @RequestParam(value = "category", required = false) String category) {
        return Map.of("items", catalogAdminService.listProviders(category));
    }

    @PostMapping("/admin/providers")
    @RequireAuth(AccessLevel.ADMIN_WRITE)
    public ProviderView createProvider(
            AuthPrincipal admin,
            @Valid @RequestBody CreateProviderRequest body) {
        return catalogAdminService.createProvider(admin.subjectId(), body);
    }

    @PatchMapping("/admin/providers/{providerId}/enabled")
    @RequireAuth(AccessLevel.ADMIN_WRITE)
    public ProviderView toggleProvider(
            AuthPrincipal admin,
            @PathVariable UUID providerId,
            @RequestBody ToggleProviderRequest body) {
        return catalogAdminService.toggleProvider(admin.subjectId(), providerId, body.enabled());
    }

    @PatchMapping("/admin/providers/{providerId}")
    @RequireAuth(AccessLevel.ADMIN_WRITE)
    public ProviderView updateProvider(
            AuthPrincipal admin,
            @PathVariable UUID providerId,
            @RequestBody UpdateProviderRequest body) {
        return catalogAdminService.updateProvider(admin.subjectId(), providerId, body);
    }

    @PostMapping("/admin/providers/{providerId}/test")
    @RequireAuth(AccessLevel.ADMIN_WRITE)
    public AdminConsoleService.ProviderTestResult testProvider(@PathVariable UUID providerId) {
        return catalogAdminService.testProvider(providerId);
    }

    @GetMapping("/admin/providers/{providerId}/upstream-models")
    @RequireAuth(AccessLevel.ADMIN_READ)
    public Map<String, List<UpstreamModelView>> listUpstreamModels(@PathVariable UUID providerId) {
        return Map.of("items", catalogAdminService.listUpstreamModels(providerId));
    }

    @GetMapping("/admin/providers/{providerId}/sandbox-template")
    @RequireAuth(AccessLevel.ADMIN_READ)
    public SandboxTemplateStatusView checkSandboxTemplate(@PathVariable UUID providerId) {
        return catalogAdminService.checkSandboxTemplate(providerId);
    }

    @PostMapping("/admin/providers/{providerId}/sandbox-template/build")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @RequireAuth(AccessLevel.ADMIN_WRITE)
    public SandboxTemplateBuildRefView buildSandboxTemplate(
            AuthPrincipal admin,
            @PathVariable UUID providerId,
            @RequestBody(required = false) BuildSandboxTemplateRequest body) {
        return catalogAdminService.buildSandboxTemplate(admin.subjectId(), providerId, body);
    }

    @GetMapping("/admin/providers/{providerId}/sandbox-template/builds/{buildId}")
    @RequireAuth(AccessLevel.ADMIN_READ)
    public E2bHttpClient.TemplateBuildStatus getSandboxTemplateBuildStatus(
            @PathVariable UUID providerId,
            @PathVariable String buildId,
            @RequestParam(value = "templateId", required = false) String templateId) {
        return catalogAdminService.getSandboxTemplateBuildStatus(providerId, templateId, buildId);
    }

    @DeleteMapping("/admin/providers/{providerId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @RequireAuth(AccessLevel.ADMIN_WRITE)
    public void deleteProvider(AuthPrincipal admin, @PathVariable UUID providerId) {
        catalogAdminService.deleteProvider(admin.subjectId(), providerId);
    }

    @GetMapping("/admin/models")
    @RequireAuth(AccessLevel.ADMIN_READ)
    public Map<String, List<ModelView>> listModels(
            @RequestParam(value = "providerId", required = false) UUID providerId,
            @RequestParam(value = "modelType", required = false) String modelType) {
        return Map.of("items", catalogAdminService.listModels(providerId, modelType));
    }

    @PostMapping("/admin/models")
    @ResponseStatus(HttpStatus.CREATED)
    @RequireAuth(AccessLevel.ADMIN_WRITE)
    public ModelView createModel(
            AuthPrincipal admin,
            @RequestBody UpsertModelRequest body) {
        return catalogAdminService.createModel(admin.subjectId(), body);
    }

    @PatchMapping("/admin/models/{id}")
    @RequireAuth(AccessLevel.ADMIN_WRITE)
    public ModelView updateModel(
            AuthPrincipal admin,
            @PathVariable UUID id,
            @RequestBody UpsertModelRequest body) {
        return catalogAdminService.updateModel(admin.subjectId(), id, body);
    }

    @DeleteMapping("/admin/models/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @RequireAuth(AccessLevel.ADMIN_WRITE)
    public void deleteModel(AuthPrincipal admin, @PathVariable UUID id) {
        catalogAdminService.deleteModel(admin.subjectId(), id);
    }

    @GetMapping("/admin/prices")
    @RequireAuth(AccessLevel.ADMIN_READ)
    public Map<String, List<ModelPrice>> listPrices(
            @RequestParam(value = "modelName", required = false) String modelName,
            @RequestParam(value = "limit", defaultValue = "100") int limit) {
        return Map.of("items", catalogAdminService.listModelPrices(modelName, limit));
    }

    @PostMapping("/admin/prices")
    @RequireAuth(AccessLevel.ADMIN_WRITE)
    public ModelPrice createPrice(
            AuthPrincipal admin,
            @Valid @RequestBody CreatePriceRequest body) {
        return catalogAdminService.createPrice(admin.subjectId(), body);
    }
}
