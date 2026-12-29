package app.maltese.yuki.execution.search;

import app.maltese.yuki.common.crypto.CredentialCipher;
import app.maltese.yuki.common.crypto.EncryptedSecret;
import app.maltese.yuki.domain.catalog.ModelCatalogRepository;
import app.maltese.yuki.domain.catalog.ModelProvider;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.function.Supplier;

/**
 * Resolves live Tavily Search credentials from {@link ModelCatalogRepository} (category {@code search})
 * with graceful fallback to static configuration when no enabled search provider is configured.
 */
public final class CatalogTavilyConfigSupplier implements Supplier<TavilySearchTool.TavilyConfig> {

    private static final Logger log = LoggerFactory.getLogger(CatalogTavilyConfigSupplier.class);

    private static final int DEFAULT_CATALOG_TIMEOUT_SECONDS = 30;
    private static final int DEFAULT_CATALOG_CACHE_TTL_SECONDS = 600;
    private static final int DEFAULT_FALLBACK_TIMEOUT_SECONDS = 20;

    private final ModelCatalogRepository catalog;
    private final CredentialCipher cipher;
    private final ObjectMapper mapper;
    private final String fallbackApiKey;
    private final String fallbackEndpoint;

    public CatalogTavilyConfigSupplier(
            ModelCatalogRepository catalog,
            CredentialCipher cipher,
            ObjectMapper mapper,
            String fallbackApiKey,
            String fallbackEndpoint) {
        this.catalog = DomainPreconditions.requireNonNull(catalog, "catalog");
        this.cipher = DomainPreconditions.requireNonNull(cipher, "cipher");
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
        this.fallbackApiKey = fallbackApiKey == null ? "" : fallbackApiKey;
        this.fallbackEndpoint = fallbackEndpoint == null ? TavilySearchTool.DEFAULT_ENDPOINT : fallbackEndpoint;
    }

    @Override
    public TavilySearchTool.TavilyConfig get() {
        ModelProvider search = catalog.findDefaultEnabledProvider("search").orElse(null);
        if (search != null && search.hasApiKey()) {
            try {
                String apiKey = cipher.decrypt(new EncryptedSecret(search.apiKeyEnc(), search.keyVersion()));
                int timeout = DEFAULT_CATALOG_TIMEOUT_SECONDS;
                int cacheTtl = DEFAULT_CATALOG_CACHE_TTL_SECONDS;
                try {
                    JsonNode extra = mapper.readTree(search.extraConfig().raw());
                    if (extra.has("timeoutSeconds") && extra.get("timeoutSeconds").isNumber()) {
                        timeout = extra.get("timeoutSeconds").asInt();
                    }
                    if (extra.has("cacheTtlSeconds") && extra.get("cacheTtlSeconds").isNumber()) {
                        cacheTtl = extra.get("cacheTtlSeconds").asInt();
                    }
                } catch (RuntimeException ex) {
                    log.warn("Failed to parse extraConfig for search provider id={}: {}",
                            search.id(), ex.getMessage());
                }
                return new TavilySearchTool.TavilyConfig(apiKey, search.baseUrl(), timeout, cacheTtl);
            } catch (RuntimeException ex) {
                log.warn("Failed to decrypt API key for search provider id={}; falling back to static config: {}",
                        search.id(), ex.getMessage());
            }
        }
        return new TavilySearchTool.TavilyConfig(
                fallbackApiKey, fallbackEndpoint, DEFAULT_FALLBACK_TIMEOUT_SECONDS, 0);
    }
}
