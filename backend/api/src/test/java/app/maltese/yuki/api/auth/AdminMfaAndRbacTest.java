package app.maltese.yuki.api.auth;

import app.maltese.yuki.api.error.ApiException;
import app.maltese.yuki.common.crypto.CredentialCipher;
import app.maltese.yuki.common.crypto.TotpCodec;
import app.maltese.yuki.domain.account.AccountStatus;
import app.maltese.yuki.domain.account.AdminAccount;
import app.maltese.yuki.domain.account.AdminAccountRepository;
import app.maltese.yuki.domain.account.AdminRole;
import app.maltese.yuki.domain.account.AdminSession;
import app.maltese.yuki.domain.account.AdminSessionRepository;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AdminMfaAndRbacTest {

    private static final Instant NOW = Instant.parse("2026-12-17T06:00:00Z");

    @Test
    void enforcesTotpMfaChallengeAndSelfProtectionOnAdminRbacUpdates() {
        AdminAccountRepository adminRepo = mock(AdminAccountRepository.class);
        AdminSessionRepository sessionRepo = mock(AdminSessionRepository.class);
        PasswordHasher hasher = new PasswordHasher();
        JwtService jwtService = new JwtService(
                "test-jwt-secret-key-at-least-32-bytes-long",
                Duration.ofHours(1), Duration.ofDays(7), new ObjectMapper(), Clock.fixed(NOW, ZoneOffset.UTC));
        byte[] key = new byte[32];
        for (int i = 0; i < key.length; i++) {
            key[i] = (byte) (i + 1);
        }
        CredentialCipher cipher = new CredentialCipher(key, "v1");

        UUID adminId = UUID.randomUUID();
        String totpSecret = TotpCodec.generateSecretBase32();
        var encrypted = cipher.encrypt(totpSecret);
        AdminAccount admin = new AdminAccount(
                adminId, "root@example.com", hasher.hash("supersecret123"), "Root",
                AdminRole.SUPER_ADMIN, AccountStatus.ACTIVE,
                encrypted.keyVersion() + ":" + encrypted.ciphertext(), true, null, NOW, NOW);

        when(adminRepo.findByEmail("root@example.com")).thenReturn(Optional.of(admin));
        when(adminRepo.findById(adminId)).thenReturn(Optional.of(admin));
        UUID sessionId = UUID.randomUUID();
        when(sessionRepo.create(eq(adminId), any(), any(), any(), any()))
                .thenReturn(new AdminSession(sessionId, adminId, "Chrome", "127.0.0.1", "UA", NOW.plusSeconds(3600), null, NOW, NOW));

        AuthService authService = new AuthService(
                null, null, null, adminRepo, sessionRepo, null,
                hasher, jwtService, cipher, null, null, new ObjectMapper(), Clock.fixed(NOW, ZoneOffset.UTC));

        AuthService.AdminLoginResult challenge = authService.loginAdminWithSession(
                "root@example.com", "supersecret123", "Chrome", "127.0.0.1", "UA");
        assertThat(challenge.mfaRequired()).isTrue();
        assertThat(challenge.accessToken()).isNull();
        assertThat(challenge.mfaToken()).isNotBlank();

        assertThatThrownBy(() -> authService.requireAdmin("Bearer " + challenge.mfaToken()))
                .isInstanceOf(ApiException.class);

        String validCode = TotpCodec.generateCode(totpSecret, NOW.getEpochSecond() / 30L);
        AuthService.AdminLoginResult verified = authService.verifyAdminMfa(
                challenge.mfaToken(), validCode, "Chrome", "127.0.0.1", "UA");
        assertThat(verified.mfaRequired()).isFalse();
        assertThat(verified.accessToken()).isNotBlank();

        assertThatThrownBy(() -> authService.updateAdminAccount(adminId, adminId, null, null, "suspended"))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> authService.updateAdminAccount(adminId, adminId, null, "admin", null))
                .isInstanceOf(ApiException.class);

        when(adminRepo.listAll(null, 50, 0)).thenReturn(List.of(admin));
        assertThat(authService.listAdmins(null, 50, 0)).hasSize(1);
    }
}
