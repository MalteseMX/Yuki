package app.maltese.yuki.execution.browser;

import app.maltese.yuki.common.crypto.CredentialCipher;
import app.maltese.yuki.common.crypto.EncryptedSecret;
import app.maltese.yuki.domain.catalog.ModelCatalogRepository;
import app.maltese.yuki.domain.catalog.ModelProvider;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.function.Supplier;

/**
 * Resolves live E2B browser sandbox configuration from {@link ModelCatalogRepository}
 * (category {@code sandbox}, protocol {@code e2b}) so credentials and template settings
 * are managed in the Admin Console and hot-reload across {@code api} and {@code worker}
 * without restarting containers.
 *
 * <p>Local Docker development mode ({@code yuki.browser.enabled=true} + {@code yuki.browser.mode=local})
 * continues to pass through directly from static infrastructure properties.
 */
public final class CatalogBrowserConfigSupplier implements Supplier<BrowserConfig> {

    private static final Logger log = LoggerFactory.getLogger(CatalogBrowserConfigSupplier.class);

    public static final String DEFAULT_E2B_TEMPLATE_ID = "yuki-browser-v1";
    public static final String DEFAULT_E2B_SANDBOX_DOMAIN = "e2b.app";

    private final ModelCatalogRepository catalog;
    private final CredentialCipher cipher;
    private final ObjectMapper mapper;
    private final BrowserConfig baseConfig;

    public CatalogBrowserConfigSupplier(
            ModelCatalogRepository catalog,
            CredentialCipher cipher,
            ObjectMapper mapper,
            BrowserConfig baseConfig) {
        this.catalog = DomainPreconditions.requireNonNull(catalog, "catalog");
        this.cipher = DomainPreconditions.requireNonNull(cipher, "cipher");
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
        this.baseConfig = DomainPreconditions.requireNonNull(baseConfig, "baseConfig");
    }

    @Override
    public BrowserConfig get() {
        if (baseConfig.isLocalMode() && baseConfig.enabled()) {
            return baseConfig;
        }
        ModelProvider sandbox = catalog.findDefaultEnabledProvider("sandbox").orElse(null);
        if (sandbox == null || !"e2b".equalsIgnoreCase(sandbox.protocol()) || !sandbox.hasApiKey()) {
            return disabledConfig();
        }
        String apiKey;
        try {
            apiKey = cipher.decrypt(new EncryptedSecret(sandbox.apiKeyEnc(), sandbox.keyVersion()));
        } catch (RuntimeException ex) {
            log.warn("Failed to decrypt API key for sandbox provider id={}: {}", sandbox.id(), ex.getMessage());
            return disabledConfig();
        }
        if (apiKey == null || apiKey.isBlank()) {
            return disabledConfig();
        }

        String templateId = DEFAULT_E2B_TEMPLATE_ID;
        String sandboxDomain = DEFAULT_E2B_SANDBOX_DOMAIN;
        Duration timeout = baseConfig.sandboxTimeout();
        String proxyUrl = baseConfig.proxyUrl();
        boolean allowPrivateNav = baseConfig.allowPrivateNav();

        try {
            JsonNode extra = mapper.readTree(sandbox.extraConfig().raw());
            if (extra != null && extra.isObject()) {
                String t = textField(extra, "templateId");
                if (!t.isBlank()) {
                    templateId = t;
                }
                String d = textField(extra, "sandboxDomain");
                if (!d.isBlank()) {
                    sandboxDomain = d;
                }
                if (extra.has("sandboxTimeoutSeconds") && extra.get("sandboxTimeoutSeconds").isNumber()) {
                    long sec = extra.get("sandboxTimeoutSeconds").asLong();
                    if (sec >= 60) {
                        timeout = Duration.ofSeconds(sec);
                    }
                }
                String p = textField(extra, "proxyUrl");
                if (!p.isBlank()) {
                    proxyUrl = p;
                }
                if (extra.has("allowPrivateNav") && extra.get("allowPrivateNav").isBoolean()) {
                    allowPrivateNav = extra.get("allowPrivateNav").asBoolean();
                }
            }
        } catch (RuntimeException ex) {
            log.warn("Failed to parse extraConfig for sandbox provider id={}: {}", sandbox.id(), ex.getMessage());
        }

        return new BrowserConfig(
                true,
                "e2b",
                baseConfig.gatewayBaseUrl(),
                sandbox.baseUrl(),
                apiKey,
                templateId,
                sandboxDomain,
                baseConfig.localDaemonBaseUrl(),
                baseConfig.localTrafficToken(),
                baseConfig.localVncPassword(),
                timeout,
                baseConfig.ticketTtl(),
                proxyUrl,
                baseConfig.restic(),
                allowPrivateNav);
    }

    private BrowserConfig disabledConfig() {
        return new BrowserConfig(
                false,
                "e2b",
                baseConfig.gatewayBaseUrl(),
                baseConfig.e2bApiBaseUrl(),
                "",
                baseConfig.e2bTemplateId(),
                baseConfig.e2bSandboxDomain(),
                baseConfig.localDaemonBaseUrl(),
                baseConfig.localTrafficToken(),
                baseConfig.localVncPassword(),
                baseConfig.sandboxTimeout(),
                baseConfig.ticketTtl(),
                baseConfig.proxyUrl(),
                baseConfig.restic(),
                baseConfig.allowPrivateNav());
    }

    private static String textField(JsonNode obj, String key) {
        JsonNode node = obj.get(key);
        return (node != null && node.isString()) ? node.asString().trim() : "";
    }
}
