package app.maltese.yuki.api.admin;

import app.maltese.yuki.api.auth.AuthService;
import app.maltese.yuki.api.auth.JwtService;
import app.maltese.yuki.api.auth.PasswordHasher;
import app.maltese.yuki.api.cache.CacheInvalidationPublisher;
import app.maltese.yuki.api.cache.CachedModelCatalogRepository;
import app.maltese.yuki.api.cache.CachedSystemSettingsRepository;
import app.maltese.yuki.api.error.ApiException;
import app.maltese.yuki.common.crypto.CredentialCipher;
import app.maltese.yuki.common.crypto.TotpCodec;
import app.maltese.yuki.domain.account.AccountStatus;
import app.maltese.yuki.domain.account.AdminAccount;
import app.maltese.yuki.domain.account.AdminAccountRepository;
import app.maltese.yuki.domain.account.AdminRole;
import app.maltese.yuki.domain.account.AdminSession;
import app.maltese.yuki.domain.account.AdminSessionRepository;
import app.maltese.yuki.domain.admin.AdminConsoleRepository;
import app.maltese.yuki.domain.audit.AuditEventRepository;
import app.maltese.yuki.domain.catalog.ModelCatalogRepository;
import app.maltese.yuki.domain.catalog.ModelProvider;
import app.maltese.yuki.domain.settings.SystemSettings;
import app.maltese.yuki.domain.settings.SystemSettingsRepository;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AdminSecurityAndCatalogServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-17T06:00:00Z");

    private static CredentialCipher testCipher() {
        byte[] key = new byte[32];
        for (int i = 0; i < 32; i++) {
            key[i] = (byte) (i + 1);
        }
        return new CredentialCipher(key, "v1");
    }

    @Test
    void validatesSystemSettingsAndPublishesInvalidation() {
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
                "gpt-5.4-mini", "low",
                "gpt-5.4-mini", "low",
                "text-embedding-3-large",
                272_000, 128_000, 0.75, 400, 40, 600);
        when(delegate.upsert(any(), any())).thenReturn(next);

        AdminConsoleService service = new AdminConsoleService(
                adminRepo, null, auditRepo, null, null, cachedSettings,
                publisher, testCipher(), new ObjectMapper());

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

    @Test
    void testProviderReportsUnconfiguredApiKeyWithoutNetworkCall() {
        AdminConsoleRepository adminRepo = mock(AdminConsoleRepository.class);
        ModelCatalogRepository catalogDelegate = mock(ModelCatalogRepository.class);
        CachedModelCatalogRepository cachedCatalog = new CachedModelCatalogRepository(
                catalogDelegate, null, Duration.ofSeconds(60), Duration.ofMinutes(5));

        UUID providerId = UUID.randomUUID();
        ModelProvider unconfigured = new ModelProvider(
                providerId, "Tavily", "search", "tavily", "https://api.tavily.com",
                "", "", "v1", 100, 10, true, 0, 0,
                app.maltese.yuki.domain.shared.JsonObject.EMPTY_OBJECT, true, NOW, NOW);
        when(catalogDelegate.findProviderById(providerId)).thenReturn(Optional.of(unconfigured));

        AdminConsoleService service = new AdminConsoleService(
                adminRepo, null, null, null, cachedCatalog, null,
                null, testCipher(), new ObjectMapper());

        AdminConsoleService.ProviderTestResult res = service.testProvider(providerId);
        assertThat(res.ok()).isFalse();
        assertThat(res.message()).contains("not configured");
    }

    @Test
    void enforcesAdminTotpMfaChallengeAndSelfProtectionOnRbacUpdate() {
        AdminAccountRepository adminRepo = mock(AdminAccountRepository.class);
        AdminSessionRepository sessionRepo = mock(AdminSessionRepository.class);
        PasswordHasher hasher = new PasswordHasher();
        JwtService jwt = new JwtService(
                "test-jwt-secret-key-at-least-32-bytes-long",
                Duration.ofHours(1), Duration.ofDays(7), new ObjectMapper(), Clock.fixed(NOW, ZoneOffset.UTC));
        CredentialCipher cipher = testCipher();

        UUID adminId = UUID.randomUUID();
        String totpSecret = TotpCodec.generateSecretBase32();
        var enc = cipher.encrypt(totpSecret);
        AdminAccount admin = new AdminAccount(
                adminId, "root@example.com", hasher.hash("supersecret123"), "Root",
                AdminRole.SUPER_ADMIN, AccountStatus.ACTIVE,
                enc.keyVersion() + ":" + enc.ciphertext(), true, null, NOW, NOW);

        when(adminRepo.findByEmail("root@example.com")).thenReturn(Optional.of(admin));
        when(adminRepo.findById(adminId)).thenReturn(Optional.of(admin));
        UUID sessionId = UUID.randomUUID();
        when(sessionRepo.create(eq(adminId), any(), any(), any(), any()))
                .thenReturn(new AdminSession(sessionId, adminId, "Chrome", "127.0.0.1", "UA", NOW.plusSeconds(3600), null, NOW, NOW));

        AuthService auth = new AuthService(
                null, null, null, adminRepo, sessionRepo, null,
                hasher, jwt, cipher, null, null, new ObjectMapper(), Clock.fixed(NOW, ZoneOffset.UTC));

        AuthService.AdminLoginResult step1 = auth.loginAdminWithSession("root@example.com", "supersecret123", "Chrome", "127.0.0.1", "UA");
        assertThat(step1.mfaRequired()).isTrue();
        assertThat(step1.accessToken()).isNull();
        assertThat(step1.mfaToken()).isNotBlank();

        // MFA challenge token must NOT pass requireAdmin directly
        assertThatThrownBy(() -> auth.requireAdmin("Bearer " + step1.mfaToken()))
                .isInstanceOf(ApiException.class);

        String validCode = TotpCodec.generateCode(totpSecret, NOW.getEpochSecond() / 30L);
        AuthService.AdminLoginResult step2 = auth.verifyAdminMfa(step1.mfaToken(), validCode, "Chrome", "127.0.0.1", "UA");
        assertThat(step2.mfaRequired()).isFalse();
        assertThat(step2.accessToken()).isNotBlank();

        // Self-suspension and self-demotion must be rejected
        assertThatThrownBy(() -> auth.updateAdminAccount(adminId, adminId, null, null, "suspended"))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> auth.updateAdminAccount(adminId, adminId, null, "admin", null))
                .isInstanceOf(ApiException.class);

        when(adminRepo.listAll(null, 50, 0)).thenReturn(List.of(admin));
        assertThat(auth.listAdmins(null, 50, 0)).hasSize(1);
    }
}
