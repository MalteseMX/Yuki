package app.maltese.yuki.api.catalog;

import app.maltese.yuki.api.admin.AdminConsoleService;
import app.maltese.yuki.common.crypto.CredentialCipher;
import app.maltese.yuki.domain.admin.AdminConsoleRepository;
import app.maltese.yuki.domain.catalog.ModelCatalogRepository;
import app.maltese.yuki.domain.catalog.ModelProvider;
import app.maltese.yuki.domain.shared.RawJson;
import app.maltese.yuki.runtime.cache.CachedModelCatalogRepository;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ProviderConnectivityTest {

    private static final Instant NOW = Instant.parse("2026-12-17T06:00:00Z");

    @Test
    void reportsUnconfiguredApiKeyWithoutMakingNetworkCall() {
        AdminConsoleRepository adminRepo = mock(AdminConsoleRepository.class);
        ModelCatalogRepository catalogDelegate = mock(ModelCatalogRepository.class);
        CachedModelCatalogRepository cachedCatalog = new CachedModelCatalogRepository(
                catalogDelegate, null, Duration.ofSeconds(60), Duration.ofMinutes(5));

        UUID providerId = UUID.randomUUID();
        ModelProvider unconfigured = new ModelProvider(
                providerId, "Tavily", "search", "tavily", "https://api.tavily.com",
                "", "", "v1", 100, 10, true, 0, 0, RawJson.EMPTY_OBJECT, true, NOW, NOW);
        when(catalogDelegate.findProviderById(providerId)).thenReturn(Optional.of(unconfigured));

        AdminConsoleService service = new AdminConsoleService(
                adminRepo, null, null, null, cachedCatalog, null,
                null, new CredentialCipher(new byte[32], "v1"), new ObjectMapper());

        AdminConsoleService.ProviderTestResult result = service.testProvider(providerId);
        assertThat(result.ok()).isFalse();
        assertThat(result.message()).contains("not configured");
    }

    @Test
    void rejectsNonHttpProviderBaseUrl() {
        AdminConsoleRepository adminRepo = mock(AdminConsoleRepository.class);
        ModelCatalogRepository catalogDelegate = mock(ModelCatalogRepository.class);
        CachedModelCatalogRepository cachedCatalog = new CachedModelCatalogRepository(
                catalogDelegate, null, Duration.ofSeconds(60), Duration.ofMinutes(5));
        CredentialCipher cipher = new CredentialCipher(new byte[32], "v1");

        UUID providerId = UUID.randomUUID();
        ModelProvider invalidScheme = new ModelProvider(
                providerId, "Bad", "llm", "openai_responses", "file:///etc/passwd",
                cipher.encrypt("sk-test").ciphertext(), "sk-t...st", "v1",
                100, 10, true, 0, 0, RawJson.EMPTY_OBJECT, true, NOW, NOW);
        when(catalogDelegate.findProviderById(providerId)).thenReturn(Optional.of(invalidScheme));

        AdminConsoleService service = new AdminConsoleService(
                adminRepo, null, null, null, cachedCatalog, null,
                null, cipher, new ObjectMapper());

        AdminConsoleService.ProviderTestResult result = service.testProvider(providerId);
        assertThat(result.ok()).isFalse();
        assertThat(result.message()).contains("http or https");
    }
}
