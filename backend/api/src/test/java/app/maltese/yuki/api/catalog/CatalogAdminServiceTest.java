package app.maltese.yuki.api.catalog;

import app.maltese.yuki.api.admin.AdminConsoleService;
import app.maltese.yuki.common.crypto.CredentialCipher;
import app.maltese.yuki.domain.audit.AuditEventRepository;
import app.maltese.yuki.domain.audit.NewAuditEvent;
import app.maltese.yuki.domain.catalog.ModelCatalogRepository;
import app.maltese.yuki.domain.catalog.ModelPrice;
import app.maltese.yuki.domain.catalog.ModelProvider;
import app.maltese.yuki.domain.shared.JsonObject;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CatalogAdminServiceTest {

    @Test
    void recordsAdminAuditLogsForCreateToggleProviderAndCreatePrice() {
        UUID adminId = UUID.randomUUID();
        UUID providerId = UUID.randomUUID();
        ModelCatalogRepository catalog = mock(ModelCatalogRepository.class);
        AdminConsoleService adminConsoleService = mock(AdminConsoleService.class);
        AuditEventRepository auditRepo = mock(AuditEventRepository.class);
        CredentialCipher cipher = CredentialCipher.fromBase64(
                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=", "v1");
        ObjectMapper mapper = new ObjectMapper();

        ModelProvider savedProvider = new ModelProvider(
                providerId, "OpenAI", "llm", "openai_responses", "https://api.openai.com/v1",
                "enc", "sk-...1234", "v1", 100, 1, true, 60, 100_000L,
                JsonObject.EMPTY_OBJECT, true, Instant.now(), Instant.now());
        when(catalog.createProvider(any())).thenReturn(savedProvider);
        when(catalog.updateProviderEnabled(providerId, false)).thenReturn(savedProvider);
        when(catalog.listModels(providerId, null, false)).thenReturn(List.of());
        when(catalog.createPrice(any())).thenReturn(new ModelPrice(
                UUID.randomUUID(), "gpt-5.4", 2_000_000, 500_000, 8_000_000, Instant.now(), Instant.now()));

        CatalogAdminService service = new CatalogAdminService(
                catalog, cipher, adminConsoleService, auditRepo, mapper);

        service.createProvider(adminId, new ProviderAdminController.CreateProviderRequest(
                "OpenAI", "llm", "openai_responses", "https://api.openai.com/v1",
                "sk-test-12345678", 100, 1, true, 60, 100_000L, null, true));
        service.toggleProvider(adminId, providerId, false);
        service.createPrice(adminId, new ProviderAdminController.CreatePriceRequest(
                "gpt-5.4", 2_000_000, 500_000, 8_000_000, Instant.now()));

        ArgumentCaptor<NewAuditEvent> captor = ArgumentCaptor.forClass(NewAuditEvent.class);
        verify(auditRepo, times(3)).record(captor.capture());
        assertThat(captor.getAllValues().stream().map(NewAuditEvent::action))
                .containsExactly("provider_create", "provider_toggle", "price_create");
    }
}
