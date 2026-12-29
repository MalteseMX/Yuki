package app.maltese.yuki.api.admin;

import app.maltese.yuki.api.error.ApiException;
import app.maltese.yuki.common.crypto.CredentialCipher;
import app.maltese.yuki.domain.admin.AdminConsoleRepository;
import app.maltese.yuki.domain.audit.AuditEventRepository;
import app.maltese.yuki.domain.settings.SystemSettings;
import app.maltese.yuki.domain.settings.SystemSettingsRepository;
import app.maltese.yuki.runtime.cache.CacheInvalidationPublisher;
import app.maltese.yuki.runtime.cache.CachedSystemSettingsRepository;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AdminSystemSettingsServiceTest {

    @Test
    void validatesSettingsAndPublishesCacheInvalidationOnUpdate() {
        AdminConsoleRepository adminRepo = mock(AdminConsoleRepository.class);
        AuditEventRepository auditRepo = mock(AuditEventRepository.class);
        SystemSettingsRepository delegate = mock(SystemSettingsRepository.class);
        CacheInvalidationPublisher publisher = mock(CacheInvalidationPublisher.class);
        CachedSystemSettingsRepository cachedSettings = new CachedSystemSettingsRepository(
                delegate, publisher, Duration.ofSeconds(60));

        SystemSettings next = new SystemSettings(
                "gpt-5.4-pro", "high",
                "gpt-5.4-mini", "low",
                "gpt-5.4-mini", "low",
                "text-embedding-3-large",
                272_000, 128_000, 0.75, 400, 40, 600);
        when(delegate.upsert(any(), any())).thenReturn(next);

        AdminConsoleService service = new AdminConsoleService(
                adminRepo, null, auditRepo, null, null, cachedSettings,
                publisher, new CredentialCipher(new byte[32], "v1"), new ObjectMapper());

        UUID adminId = UUID.randomUUID();
        SystemSettings saved = service.updateSystemSettings(adminId, Map.of(
                "defaultModel", "gpt-5.4-pro",
                "defaultReasoningEffort", "high",
                "compactRatio", 0.75));
        assertThat(saved.defaultModel()).isEqualTo("gpt-5.4-pro");
        verify(publisher).publish(CacheInvalidationPublisher.SCOPE_SYSTEM_SETTINGS);

        assertThatThrownBy(() -> service.updateSystemSettings(adminId, Map.of("compactRatio", 1.5)))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.updateSystemSettings(adminId, Map.of("defaultReasoningEffort", "ultra")))
                .isInstanceOf(ApiException.class);
    }
}
