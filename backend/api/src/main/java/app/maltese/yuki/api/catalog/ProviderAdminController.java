package app.maltese.yuki.api.catalog;

import app.maltese.yuki.api.auth.AuthService;
import app.maltese.yuki.api.response.ApiResponse;
import app.maltese.yuki.api.web.RequestId;
import app.maltese.yuki.common.crypto.CredentialCipher;
import app.maltese.yuki.common.crypto.EncryptedSecret;
import app.maltese.yuki.domain.catalog.ModelCatalogRepository;
import app.maltese.yuki.domain.catalog.ModelPrice;
import app.maltese.yuki.domain.catalog.ModelProvider;
import app.maltese.yuki.domain.catalog.NewModelPrice;
import app.maltese.yuki.domain.catalog.NewModelProvider;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin")
public final class ProviderAdminController {

    private final AuthService authService;
    private final ModelCatalogRepository catalog;
    private final CredentialCipher cipher;

    public ProviderAdminController(
            AuthService authService,
            ModelCatalogRepository catalog,
            CredentialCipher cipher) {
        this.authService = authService;
        this.catalog = catalog;
        this.cipher = cipher;
    }

    public record CreateProviderRequest(
            @NotBlank String name,
            @NotBlank String baseUrl,
            @NotBlank String apiKey,
            int weight,
            int priority,
            boolean enabled,
            @Min(0) int rpmLimit,
            @Min(0) long tpmLimit
    ) {
    }

    public record ToggleProviderRequest(boolean enabled) {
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
            String protocol,
            String baseUrl,
            int weight,
            int priority,
            boolean enabled,
            int rpmLimit,
            long tpmLimit,
            Instant updatedAt
    ) {
        static ProviderView from(ModelProvider p) {
            return new ProviderView(
                    p.id(), p.name(), p.protocol(), p.baseUrl(), p.weight(), p.priority(),
                    p.enabled(), p.rpmLimit(), p.tpmLimit(), p.updatedAt());
        }
    }

    @GetMapping("/providers")
    public ApiResponse<List<ProviderView>> listProviders(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            HttpServletRequest request) {
        authService.requireAdmin(authHeader);
        List<ProviderView> views = catalog.listAllProviders().stream().map(ProviderView::from).toList();
        return ApiResponse.ok(RequestId.from(request), views);
    }

    @PostMapping("/providers")
    public ApiResponse<ProviderView> createProvider(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @Valid @RequestBody CreateProviderRequest body,
            HttpServletRequest request) {
        authService.requireAdmin(authHeader);
        EncryptedSecret secret = cipher.encrypt(body.apiKey());
        ModelProvider created = catalog.createProvider(new NewModelProvider(
                body.name(),
                "openai_responses",
                body.baseUrl(),
                secret.ciphertext(),
                secret.keyVersion(),
                body.weight() <= 0 ? 100 : body.weight(),
                body.priority(),
                body.enabled(),
                body.rpmLimit(),
                body.tpmLimit()));
        return ApiResponse.ok(RequestId.from(request), ProviderView.from(created));
    }

    @PatchMapping("/providers/{providerId}/enabled")
    public ApiResponse<ProviderView> toggleProvider(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable UUID providerId,
            @RequestBody ToggleProviderRequest body,
            HttpServletRequest request) {
        authService.requireAdmin(authHeader);
        ModelProvider updated = catalog.updateProviderEnabled(providerId, body.enabled());
        return ApiResponse.ok(RequestId.from(request), ProviderView.from(updated));
    }

    @PostMapping("/prices")
    public ApiResponse<ModelPrice> createPrice(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @Valid @RequestBody CreatePriceRequest body,
            HttpServletRequest request) {
        authService.requireAdmin(authHeader);
        ModelPrice created = catalog.createPrice(new NewModelPrice(
                body.modelName(),
                body.inputMicrosPer1M(),
                body.cachedInputMicrosPer1M(),
                body.outputMicrosPer1M(),
                body.effectiveFrom()));
        return ApiResponse.ok(RequestId.from(request), created);
    }
}
