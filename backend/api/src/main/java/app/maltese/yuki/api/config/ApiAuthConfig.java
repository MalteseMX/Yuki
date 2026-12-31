package app.maltese.yuki.api.config;

import app.maltese.yuki.api.auth.AuthSecuritySettingsService;
import app.maltese.yuki.api.auth.AuthService;
import app.maltese.yuki.api.auth.EmailVerificationService;
import app.maltese.yuki.api.auth.JwtService;
import app.maltese.yuki.api.auth.PasswordHasher;
import app.maltese.yuki.api.auth.SmtpSettingsService;
import app.maltese.yuki.api.auth.TurnstileVerifier;
import app.maltese.yuki.common.crypto.CredentialCipher;
import app.maltese.yuki.common.redis.RedisKeys;
import app.maltese.yuki.domain.account.AdminAccountRepository;
import app.maltese.yuki.domain.account.AdminSessionRepository;
import app.maltese.yuki.domain.account.UserAccountRepository;
import app.maltese.yuki.domain.account.UserDeviceRepository;
import app.maltese.yuki.domain.account.UserSessionRepository;
import app.maltese.yuki.domain.audit.AuditEventRepository;
import app.maltese.yuki.domain.billing.CreditRepository;
import app.maltese.yuki.domain.llm.RateLimitPort;
import app.maltese.yuki.domain.settings.SystemSettingsRepository;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Duration;

@Configuration
public class ApiAuthConfig {

    @Bean
    public PasswordHasher passwordHasher() {
        return new PasswordHasher();
    }

    @Bean
    public TurnstileVerifier turnstileVerifier(ObjectMapper mapper) {
        return new TurnstileVerifier(mapper);
    }

    @Bean
    public AuthSecuritySettingsService authSecuritySettingsService(
            ObjectProvider<SystemSettingsRepository> systemSettingsProvider,
            CredentialCipher cipher,
            ObjectProvider<AuditEventRepository> auditProvider,
            ObjectMapper mapper,
            @Value("${yuki.auth.registration-enabled:true}") boolean registrationEnabled) {
        return new AuthSecuritySettingsService(
                systemSettingsProvider.getIfAvailable(),
                cipher,
                auditProvider.getIfAvailable(),
                mapper,
                registrationEnabled);
    }

    @Bean
    public SmtpSettingsService smtpSettingsService(
            ObjectProvider<SystemSettingsRepository> systemSettingsProvider,
            CredentialCipher cipher,
            ObjectProvider<AuditEventRepository> auditProvider,
            ObjectMapper mapper) {
        return new SmtpSettingsService(
                systemSettingsProvider.getIfAvailable(),
                cipher,
                auditProvider.getIfAvailable(),
                mapper);
    }

    @Bean
    public EmailVerificationService emailVerificationService(
            StringRedisTemplate redis,
            RedisKeys redisKeys,
            SmtpSettingsService smtpSettingsService,
            AuthSecuritySettingsService authSecuritySettingsService,
            TurnstileVerifier turnstileVerifier,
            UserAccountRepository users) {
        return new EmailVerificationService(
                redis,
                redisKeys,
                smtpSettingsService,
                authSecuritySettingsService,
                turnstileVerifier,
                users);
    }

    @Bean
    public JwtService jwtService(
            @Value("${yuki.auth.jwt-secret}") String secret,
            @Value("${yuki.auth.access-ttl-seconds:3600}") long accessTtlSeconds,
            @Value("${yuki.auth.refresh-ttl-seconds:2592000}") long refreshTtlSeconds,
            ObjectMapper mapper,
            Clock clock) {
        return new JwtService(
                secret,
                Duration.ofSeconds(accessTtlSeconds),
                Duration.ofSeconds(refreshTtlSeconds),
                mapper,
                clock);
    }

    @Bean
    public AuthService authService(
            UserAccountRepository users,
            UserSessionRepository sessions,
            UserDeviceRepository devices,
            AdminAccountRepository admins,
            AdminSessionRepository adminSessions,
            CreditRepository credits,
            PasswordHasher passwordHasher,
            JwtService jwtService,
            CredentialCipher cipher,
            StringRedisTemplate redis,
            RedisKeys redisKeys,
            ObjectMapper mapper,
            Clock clock,
            ObjectProvider<RateLimitPort> rateLimitPortProvider,
            @Value("${yuki.auth.registration-enabled:true}") boolean registrationEnabled,
            AuthSecuritySettingsService authSecuritySettingsService,
            TurnstileVerifier turnstileVerifier,
            SmtpSettingsService smtpSettingsService,
            EmailVerificationService emailVerificationService) {
        return new AuthService(
                users, sessions, devices, admins, adminSessions, credits, passwordHasher,
                jwtService, cipher, redis, redisKeys, mapper, clock,
                rateLimitPortProvider.getIfAvailable(),
                registrationEnabled,
                authSecuritySettingsService,
                turnstileVerifier,
                smtpSettingsService,
                emailVerificationService);
    }

    @Bean
    public ApplicationRunner bootstrapAdminRunner(
            AuthService authService,
            @Value("${YUKI_BOOTSTRAP_ADMIN_EMAIL:}") String email,
            @Value("${YUKI_BOOTSTRAP_ADMIN_PASSWORD:}") String password) {
        return args -> authService.bootstrapAdminIfEmpty(email, password);
    }
}
