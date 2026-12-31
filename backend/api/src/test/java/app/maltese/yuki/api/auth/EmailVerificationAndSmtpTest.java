package app.maltese.yuki.api.auth;

import app.maltese.yuki.api.error.ApiException;
import app.maltese.yuki.common.crypto.CredentialCipher;
import app.maltese.yuki.common.redis.RedisKeys;
import app.maltese.yuki.domain.account.AccountStatus;
import app.maltese.yuki.domain.account.AdminAccountRepository;
import app.maltese.yuki.domain.account.UserAccount;
import app.maltese.yuki.domain.account.UserAccountRepository;
import app.maltese.yuki.domain.account.UserDeviceRepository;
import app.maltese.yuki.domain.account.UserSession;
import app.maltese.yuki.domain.account.UserSessionRepository;
import app.maltese.yuki.domain.audit.AuditEventRepository;
import app.maltese.yuki.domain.billing.CreditRepository;
import app.maltese.yuki.domain.settings.SystemSettings;
import app.maltese.yuki.domain.settings.SystemSettingsRepository;
import app.maltese.yuki.domain.shared.RawJson;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EmailVerificationAndSmtpTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final CredentialCipher CIPHER = CredentialCipher.fromBase64(
            "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=", "v1");
    private static final Pattern SIX_DIGITS = Pattern.compile("(\\d{6})");

    private static SystemSettingsRepository inMemorySettings(Map<String, String> store) {
        return new SystemSettingsRepository() {
            @Override
            public Map<String, String> loadRaw() {
                return Map.copyOf(store);
            }

            @Override
            public SystemSettings load() {
                return SystemSettings.DEFAULTS;
            }

            @Override
            public SystemSettings upsert(Map<String, String> jsonValuesByKey, UUID updatedBy) {
                store.putAll(jsonValuesByKey);
                return SystemSettings.DEFAULTS;
            }
        };
    }

    @SuppressWarnings("unchecked")
    private static StringRedisTemplate fakeRedis(Map<String, String> kv) {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        when(redis.hasKey(anyString())).thenAnswer(inv -> kv.containsKey(inv.getArgument(0)));
        when(redis.delete(anyString())).thenAnswer(inv -> kv.remove(inv.getArgument(0)) != null);
        when(ops.get(anyString())).thenAnswer(inv -> kv.get(inv.getArgument(0)));
        when(ops.getAndDelete(anyString())).thenAnswer(inv -> kv.remove(inv.getArgument(0)));
        doAnswer(inv -> {
            kv.put(inv.getArgument(0), inv.getArgument(1));
            return null;
        }).when(ops).set(anyString(), anyString(), any(Duration.class));
        when(ops.increment(anyString())).thenAnswer(inv -> {
            String key = inv.getArgument(0);
            long next = Long.parseLong(kv.getOrDefault(key, "0")) + 1L;
            kv.put(key, Long.toString(next));
            return next;
        });
        return redis;
    }

    @Test
    void encryptsSmtpPasswordValidatesConfigAndTestsDelivery() {
        Map<String, String> store = new LinkedHashMap<>();
        List<String> sentTo = new ArrayList<>();
        SmtpSettingsService smtp = new SmtpSettingsService(
                inMemorySettings(store),
                CIPHER,
                mock(AuditEventRepository.class),
                MAPPER,
                (settings, plainPassword, toEmail, subject, plainText, htmlBody) -> {
                    assertThat(plainPassword).isEqualTo("smtp-secret-999");
                    sentTo.add(toEmail);
                });

        // Cannot enable email verification without host & fromAddress
        assertThatThrownBy(() -> smtp.update(UUID.randomUUID(),
                new SmtpSettingsService.UpdateSmtpSettingsRequest(
                        true, "", 465, "ssl", "", "", false, "", "Yuki")))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("SMTP");

        SmtpSettingsService.AdminSmtpSettingsView saved = smtp.update(UUID.randomUUID(),
                new SmtpSettingsService.UpdateSmtpSettingsRequest(
                        true,
                        "smtp.example.com",
                        465,
                        "ssl",
                        "noreply@example.com",
                        "smtp-secret-999",
                        false,
                        "noreply@example.com",
                        "Yuki"));

        assertThat(saved.emailVerificationRequired()).isTrue();
        assertThat(saved.smtpConfigured()).isTrue();
        assertThat(saved.hasSmtpPassword()).isTrue();
        assertThat(saved.smtpPasswordHint()).doesNotContain("smtp-secret-999");
        assertThat(smtp.isEmailVerificationEffective()).isTrue();

        SmtpSettingsService.SmtpTestResult testRes = smtp.sendTestEmail(UUID.randomUUID(), "admin@example.com");
        assertThat(testRes.ok()).isTrue();
        assertThat(sentTo).containsExactly("admin@example.com");
    }

    @Test
    void issuesVerifiesLocksOutAndMarksEmailVerifiedOnRegistration() {
        Map<String, String> store = new LinkedHashMap<>();
        SystemSettingsRepository settingsRepo = inMemorySettings(store);
        AtomicReference<String> lastPlainBody = new AtomicReference<>();

        SmtpSettingsService smtp = new SmtpSettingsService(
                settingsRepo,
                CIPHER,
                mock(AuditEventRepository.class),
                MAPPER,
                (settings, plainPassword, toEmail, subject, plainText, htmlBody) -> lastPlainBody.set(plainText));
        smtp.update(UUID.randomUUID(), new SmtpSettingsService.UpdateSmtpSettingsRequest(
                true, "smtp.example.com", 465, "ssl", "mailer", "pw123456", false, "noreply@example.com", "Yuki"));

        AuthSecuritySettingsService sec = new AuthSecuritySettingsService(
                settingsRepo, CIPHER, mock(AuditEventRepository.class), MAPPER, true);

        Map<String, String> kv = new ConcurrentHashMap<>();
        StringRedisTemplate redis = fakeRedis(kv);
        RedisKeys keys = RedisKeys.of("test");

        UserAccountRepository users = mock(UserAccountRepository.class);
        when(users.findByEmail(anyString())).thenReturn(Optional.empty());
        when(users.findByUsername(anyString())).thenReturn(Optional.empty());
        UUID userId = UUID.randomUUID();
        Instant fixedNow = Instant.parse("2026-12-31T10:00:00Z");
        when(users.create(any())).thenReturn(new UserAccount(
                userId, "alice@example.com", "alice", "hash", "Alice", null,
                AccountStatus.ACTIVE, null, "", false, "", RawJson.EMPTY_OBJECT,
                fixedNow, fixedNow, null));

        UserSessionRepository sessions = mock(UserSessionRepository.class);
        when(sessions.create(any(), any(), any(), any(), any(), any())).thenReturn(new UserSession(
                UUID.randomUUID(), userId, "h", "dev", "Web",
                app.maltese.yuki.domain.account.DevicePlatform.WEB,
                fixedNow.plusSeconds(3600), fixedNow, null, fixedNow));

        EmailVerificationService emailVerification = new EmailVerificationService(
                redis, keys, smtp, sec, new TurnstileVerifier(MAPPER), users);

        AuthService authService = new AuthService(
                users,
                sessions,
                mock(UserDeviceRepository.class),
                mock(AdminAccountRepository.class),
                null,
                mock(CreditRepository.class),
                new PasswordHasher(),
                new JwtService("test-jwt-secret-at-least-32-bytes-long-123456",
                        Duration.ofHours(1), Duration.ofDays(30), MAPPER, Clock.fixed(fixedNow, ZoneOffset.UTC)),
                CIPHER,
                redis,
                keys,
                MAPPER,
                Clock.fixed(fixedNow, ZoneOffset.UTC),
                null,
                true,
                sec,
                new TurnstileVerifier(MAPPER),
                smtp,
                emailVerification);

        assertThat(authService.getPublicAuthConfig().emailVerificationRequired()).isTrue();

        EmailVerificationService.SendEmailCodeResult sent = authService.sendRegistrationEmailCode(
                "alice@example.com", "203.0.113.5", null);
        assertThat(sent.cooldownSeconds()).isEqualTo(60);
        assertThat(sent.expiresInSeconds()).isEqualTo(600);

        // Cooldown prevents immediate resend
        assertThatThrownBy(() -> authService.sendRegistrationEmailCode("alice@example.com", "203.0.113.5", null))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("60");

        Matcher m = SIX_DIGITS.matcher(lastPlainBody.get());
        assertThat(m.find()).isTrue();
        String code = m.group(1);

        // Wrong code rejected without consuming on 1st try
        assertThatThrownBy(() -> authService.register(
                "alice@example.com", "alice", "Password123!", "Alice", "UTC",
                "dev-1", "Web", "web", "203.0.113.5", null, "000000"))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("验证码");

        // Correct code registers & marks email verified
        AuthService.AuthTokensView registered = authService.register(
                "alice@example.com", "alice", "Password123!", "Alice", "UTC",
                "dev-1", "Web", "web", "203.0.113.5", null, code);
        assertThat(registered.user().emailVerified()).isTrue();
        assertThat(registered.user().emailVerifiedAt()).isEqualTo(fixedNow);
        verify(users).markEmailVerified(userId, fixedNow);

        // Replaying the same code fails
        assertThatThrownBy(() -> emailVerification.verifyAndConsumeRegistrationCode("alice@example.com", code))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("过期");
    }

    @Test
    void invalidatesEmailCodeAfterFiveWrongAttempts() {
        Map<String, String> store = new LinkedHashMap<>();
        SystemSettingsRepository settingsRepo = inMemorySettings(store);
        AtomicReference<String> lastBody = new AtomicReference<>();

        SmtpSettingsService smtp = new SmtpSettingsService(
                settingsRepo, CIPHER, mock(AuditEventRepository.class), MAPPER,
                (s, pw, to, sub, txt, html) -> lastBody.set(txt));
        smtp.update(UUID.randomUUID(), new SmtpSettingsService.UpdateSmtpSettingsRequest(
                true, "smtp.example.com", 587, "starttls", "", "", false, "noreply@example.com", "Yuki"));

        AuthSecuritySettingsService sec = new AuthSecuritySettingsService(
                settingsRepo, CIPHER, mock(AuditEventRepository.class), MAPPER, true);

        Map<String, String> kv = new ConcurrentHashMap<>();
        EmailVerificationService svc = new EmailVerificationService(
                fakeRedis(kv), RedisKeys.of("test"), smtp, sec, new TurnstileVerifier(MAPPER), null);

        svc.sendRegistrationCode("bob@example.com", "198.51.100.7", null);
        Matcher m = SIX_DIGITS.matcher(lastBody.get());
        assertThat(m.find()).isTrue();
        String realCode = m.group(1);
        String wrongCode = realCode.equals("123456") ? "654321" : "123456";

        for (int i = 0; i < 4; i++) {
            assertThatThrownBy(() -> svc.verifyAndConsumeRegistrationCode("bob@example.com", wrongCode))
                    .isInstanceOf(ApiException.class)
                    .hasMessageContaining("不正确");
        }
        assertThatThrownBy(() -> svc.verifyAndConsumeRegistrationCode("bob@example.com", wrongCode))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("错误次数过多");

        // Even the real code is now invalidated
        assertThatThrownBy(() -> svc.verifyAndConsumeRegistrationCode("bob@example.com", realCode))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("过期");
    }

    @Test
    void resetsPasswordViaEmailCodeAndRevokesAllSessionsWithoutEnumeratingMissingAccounts() {
        Map<String, String> store = new LinkedHashMap<>();
        SystemSettingsRepository settingsRepo = inMemorySettings(store);
        AtomicReference<String> lastBody = new AtomicReference<>();

        SmtpSettingsService smtp = new SmtpSettingsService(
                settingsRepo, CIPHER, mock(AuditEventRepository.class), MAPPER,
                (s, pw, to, sub, txt, html) -> lastBody.set(txt));
        smtp.update(UUID.randomUUID(), new SmtpSettingsService.UpdateSmtpSettingsRequest(
                false, "smtp.example.com", 465, "ssl", "mailer", "pw123456", false, "noreply@example.com", "Yuki"));

        AuthSecuritySettingsService sec = new AuthSecuritySettingsService(
                settingsRepo, CIPHER, mock(AuditEventRepository.class), MAPPER, true);

        Map<String, String> kv = new ConcurrentHashMap<>();
        StringRedisTemplate redis = fakeRedis(kv);
        RedisKeys keys = RedisKeys.of("test");

        UUID userId = UUID.randomUUID();
        Instant fixedNow = Instant.parse("2026-12-31T10:30:00Z");
        UserAccountRepository users = mock(UserAccountRepository.class);
        when(users.findByEmail("missing@example.com")).thenReturn(Optional.empty());
        when(users.findByEmail("alice@example.com")).thenReturn(Optional.of(new UserAccount(
                userId, "alice@example.com", "alice", "old-hash", "Alice", null,
                AccountStatus.ACTIVE, null, "", false, "", RawJson.EMPTY_OBJECT,
                fixedNow, fixedNow, null)));

        UserSessionRepository sessions = mock(UserSessionRepository.class);
        EmailVerificationService emailSvc = new EmailVerificationService(
                redis, keys, smtp, sec, new TurnstileVerifier(MAPPER), users);

        AuthService authService = new AuthService(
                users, sessions, mock(UserDeviceRepository.class), mock(AdminAccountRepository.class),
                null, mock(CreditRepository.class), new PasswordHasher(),
                new JwtService("test-jwt-secret-at-least-32-bytes-long-123456",
                        Duration.ofHours(1), Duration.ofDays(30), MAPPER, Clock.fixed(fixedNow, ZoneOffset.UTC)),
                CIPHER, redis, keys, MAPPER, Clock.fixed(fixedNow, ZoneOffset.UTC),
                null, true, sec, new TurnstileVerifier(MAPPER), smtp, emailSvc);

        assertThat(authService.getPublicAuthConfig().passwordResetEnabled()).isTrue();

        // Unknown email still succeeds silently without sending email (anti-enumeration)
        EmailVerificationService.SendEmailCodeResult unknownRes = authService.requestPasswordReset(
                "missing@example.com", "203.0.113.8", null);
        assertThat(unknownRes.cooldownSeconds()).isEqualTo(60);
        assertThat(lastBody.get()).isNull();

        // Registered email receives 6-digit code
        authService.requestPasswordReset("alice@example.com", "203.0.113.8", null);
        assertThat(lastBody.get()).isNotNull();
        Matcher m = SIX_DIGITS.matcher(lastBody.get());
        assertThat(m.find()).isTrue();
        String code = m.group(1);

        authService.resetPassword("alice@example.com", code, "NewStrongPass99!");
        verify(users).updatePasswordHash(org.mockito.ArgumentMatchers.eq(userId), anyString());
        verify(users).markEmailVerified(userId, fixedNow);
        verify(sessions).revokeAllForUser(userId, fixedNow);

        // Replaying the consumed code fails
        assertThatThrownBy(() -> authService.resetPassword("alice@example.com", code, "AnotherPass99!"))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("过期");
    }
}
