package app.maltese.yuki.api.auth;

import app.maltese.yuki.api.error.ApiException;
import app.maltese.yuki.api.error.ErrorCode;
import app.maltese.yuki.common.crypto.Hashing;
import app.maltese.yuki.common.redis.RedisKeys;
import app.maltese.yuki.domain.account.UserAccountRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Locale;

/**
 * Generates, rate-limits, delivers, and single-use verifies 6-digit registration email codes
 * stored as SHA-256 hashes in Redis.
 */
public final class EmailVerificationService {

    private static final Logger log = LoggerFactory.getLogger(EmailVerificationService.class);

    static final Duration CODE_TTL = Duration.ofMinutes(10);
    static final Duration COOLDOWN_TTL = Duration.ofSeconds(60);
    static final int MAX_VERIFY_ATTEMPTS = 5;
    static final long SEND_IP_PER_HOUR = 15L;
    static final long SEND_EMAIL_PER_HOUR = 5L;

    private static final SecureRandom RNG = new SecureRandom();

    public record SendEmailCodeResult(
            int cooldownSeconds,
            int expiresInSeconds
    ) {
    }

    private final StringRedisTemplate redis;
    private final RedisKeys redisKeys;
    private final SmtpSettingsService smtpSettings;
    private final AuthSecuritySettingsService securitySettings;
    private final TurnstileVerifier turnstileVerifier;
    private final UserAccountRepository users;

    public EmailVerificationService(
            StringRedisTemplate redis,
            RedisKeys redisKeys,
            SmtpSettingsService smtpSettings,
            AuthSecuritySettingsService securitySettings,
            TurnstileVerifier turnstileVerifier,
            UserAccountRepository users) {
        this.redis = redis;
        this.redisKeys = redisKeys;
        this.smtpSettings = smtpSettings;
        this.securitySettings = securitySettings;
        this.turnstileVerifier = turnstileVerifier;
        this.users = users;
    }

    public SendEmailCodeResult sendRegistrationCode(String rawEmail, String clientIp, String turnstileToken) {
        AuthSecuritySettingsService.AuthSecuritySettings sec = securitySettings != null
                ? securitySettings.load()
                : new AuthSecuritySettingsService.AuthSecuritySettings(
                true, false, "", "", "v1", "", java.util.List.of(), true);
        if (!sec.registrationEnabled()) {
            throw new ApiException(ErrorCode.FORBIDDEN, "public registration is disabled");
        }
        if (smtpSettings == null || !smtpSettings.isEmailVerificationEffective()) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "当前未开启邮箱验证码注册");
        }
        if (redis == null || redisKeys == null) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR, "verification code store unavailable");
        }

        String normalizedEmail = normalizeEmail(rawEmail);
        if (sec.blockDisposableEmails() && EmailHygiene.isDisposableEmail(normalizedEmail)) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "disposable email addresses are not allowed");
        }
        if (users != null && users.findByEmail(normalizedEmail).isPresent()) {
            throw new ApiException(ErrorCode.CONFLICT, "email already exists");
        }

        String emailHash = Hashing.sha256Hex(normalizedEmail);
        String cooldownKey = redisKeys.prefix() + "email_code:reg_cd:" + emailHash;
        if (Boolean.TRUE.equals(redis.hasKey(cooldownKey))) {
            throw new ApiException(ErrorCode.RATE_LIMITED, "验证码发送过于频繁，请 60 秒后重试");
        }

        enforceHourlySendLimits(clientIp, EmailHygiene.normalizeForRateLimit(normalizedEmail));

        // Verify Turnstile BEFORE dispatching SMTP mail to prevent mail-bombing abuse.
        if (sec.turnstileEnabled() && turnstileVerifier != null && securitySettings != null) {
            String secret = securitySettings.decryptTurnstileSecret(sec);
            turnstileVerifier.verify(secret, turnstileToken, clientIp, "register", sec.turnstileAllowedHostnames());
        }

        String code = String.format(Locale.ROOT, "%06d", RNG.nextInt(1_000_000));
        String codeHash = Hashing.sha256Hex(normalizedEmail + ":" + code);
        String codeKey = codeKey(emailHash);
        String attemptsKey = attemptsKey(emailHash);

        redis.opsForValue().set(codeKey, codeHash, CODE_TTL);
        redis.delete(attemptsKey);
        redis.opsForValue().set(cooldownKey, "1", COOLDOWN_TTL);

        String plainText = "您的 Yuki 注册验证码为：" + code + "（10 分钟内有效，请勿泄露给他人）。如非本人操作请忽略此邮件。";
        String htmlBody = """
                <div style="font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,sans-serif;max-width:480px;margin:0 auto;padding:24px;color:#111827;">
                  <h2 style="margin:0 0 12px;font-size:18px;">Yuki 注册验证码</h2>
                  <p style="margin:0 0 16px;font-size:14px;line-height:1.6;color:#4b5563;">
                    您正在注册 Yuki 账号，请在 10 分钟内输入以下 6 位验证码：
                  </p>
                  <div style="display:inline-block;padding:12px 24px;border-radius:12px;background:#f3f4f6;font-size:28px;font-weight:700;letter-spacing:6px;color:#111827;">
                    %s
                  </div>
                  <p style="margin:16px 0 0;font-size:12px;color:#6b7280;">
                    验证码 10 分钟内有效且仅可使用一次。如非本人操作，请忽略此邮件。
                  </p>
                </div>
                """.formatted(code);

        try {
            smtpSettings.sendMail(normalizedEmail, "Yuki 注册验证码：" + code, plainText, htmlBody);
        } catch (RuntimeException ex) {
            // Roll back code & cooldown on delivery error so the user can retry once SMTP recovers.
            try {
                redis.delete(codeKey);
                redis.delete(cooldownKey);
            } catch (RuntimeException ignored) {
                // best effort
            }
            log.warn("Failed to deliver registration email code to {}: {}", emailHash, ex.getMessage());
            throw new ApiException(ErrorCode.INTERNAL_ERROR, "验证码邮件发送失败，请稍后重试或联系管理员检查 SMTP 配置");
        }

        return new SendEmailCodeResult((int) COOLDOWN_TTL.toSeconds(), (int) CODE_TTL.toSeconds());
    }

    public SendEmailCodeResult sendPasswordResetCode(String rawEmail, String clientIp, String turnstileToken) {
        if (smtpSettings == null || !smtpSettings.load().isSmtpConfigured()) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "当前站点未配置邮件服务，请联系管理员重置密码");
        }
        if (redis == null || redisKeys == null) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR, "verification code store unavailable");
        }

        String normalizedEmail = normalizeEmail(rawEmail);
        String emailHash = Hashing.sha256Hex(normalizedEmail);
        String cooldownKey = redisKeys.prefix() + "email_code:pwd_cd:" + emailHash;
        if (Boolean.TRUE.equals(redis.hasKey(cooldownKey))) {
            throw new ApiException(ErrorCode.RATE_LIMITED, "验证码发送过于频繁，请 60 秒后重试");
        }

        enforceHourlySendLimits(clientIp, EmailHygiene.normalizeForRateLimit(normalizedEmail));

        AuthSecuritySettingsService.AuthSecuritySettings sec = securitySettings != null
                ? securitySettings.load()
                : new AuthSecuritySettingsService.AuthSecuritySettings(
                true, false, "", "", "v1", "", java.util.List.of(), true);
        if (sec.turnstileEnabled() && turnstileVerifier != null && securitySettings != null) {
            String secret = securitySettings.decryptTurnstileSecret(sec);
            turnstileVerifier.verify(secret, turnstileToken, clientIp, "password_reset", sec.turnstileAllowedHostnames());
        }

        // Set cooldown regardless of account existence to avoid account enumeration.
        redis.opsForValue().set(cooldownKey, "1", COOLDOWN_TTL);

        var existingUser = users == null ? java.util.Optional.<app.maltese.yuki.domain.account.UserAccount>empty()
                : users.findByEmail(normalizedEmail).filter(u -> u.deletedAt() == null);
        if (existingUser.isEmpty()) {
            return new SendEmailCodeResult((int) COOLDOWN_TTL.toSeconds(), (int) CODE_TTL.toSeconds());
        }

        String code = String.format(Locale.ROOT, "%06d", RNG.nextInt(1_000_000));
        String codeHash = Hashing.sha256Hex(normalizedEmail + ":" + code);
        String codeKey = resetCodeKey(emailHash);
        String attemptsKey = resetAttemptsKey(emailHash);

        redis.opsForValue().set(codeKey, codeHash, CODE_TTL);
        redis.delete(attemptsKey);

        String plainText = "您的 Yuki 密码重置验证码为：" + code + "（10 分钟内有效，请勿泄露给他人）。如非本人操作请立即忽略。";
        String htmlBody = """
                <div style="font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,sans-serif;max-width:480px;margin:0 auto;padding:24px;color:#111827;">
                  <h2 style="margin:0 0 12px;font-size:18px;">Yuki 密码重置验证码</h2>
                  <p style="margin:0 0 16px;font-size:14px;line-height:1.6;color:#4b5563;">
                    您正在申请重置 Yuki 账号密码，请在 10 分钟内输入以下 6 位验证码：
                  </p>
                  <div style="display:inline-block;padding:12px 24px;border-radius:12px;background:#f3f4f6;font-size:28px;font-weight:700;letter-spacing:6px;color:#111827;">
                    %s
                  </div>
                  <p style="margin:16px 0 0;font-size:12px;color:#6b7280;">
                    验证码 10 分钟内有效且仅可使用一次。重置密码后所有既有设备登录将会自动失效。如非本人操作，请忽略此邮件。
                  </p>
                </div>
                """.formatted(code);

        try {
            smtpSettings.sendMail(normalizedEmail, "Yuki 密码重置验证码：" + code, plainText, htmlBody);
        } catch (RuntimeException ex) {
            try {
                redis.delete(codeKey);
                redis.delete(cooldownKey);
            } catch (RuntimeException ignored) {
                // best effort
            }
            log.warn("Failed to deliver password reset code to {}: {}", emailHash, ex.getMessage());
            throw new ApiException(ErrorCode.INTERNAL_ERROR, "验证码邮件发送失败，请稍后重试或联系管理员检查 SMTP 配置");
        }

        return new SendEmailCodeResult((int) COOLDOWN_TTL.toSeconds(), (int) CODE_TTL.toSeconds());
    }

    public void verifyAndConsumePasswordResetCode(String normalizedEmail, String rawCode) {
        verifyAndConsumeCode(normalizedEmail, rawCode, true);
    }

    public void verifyAndConsumeRegistrationCode(String normalizedEmail, String rawCode) {
        verifyAndConsumeCode(normalizedEmail, rawCode, false);
    }

    private void verifyAndConsumeCode(String normalizedEmail, String rawCode, boolean isPasswordReset) {
        String code = rawCode == null ? "" : rawCode.trim();
        if (!code.matches("\\d{6}")) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "请输入 6 位数字邮箱验证码");
        }
        if (redis == null || redisKeys == null) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR, "verification code store unavailable");
        }

        String email = normalizeEmail(normalizedEmail);
        String emailHash = Hashing.sha256Hex(email);
        String codeKey = isPasswordReset ? resetCodeKey(emailHash) : codeKey(emailHash);
        String attemptsKey = isPasswordReset ? resetAttemptsKey(emailHash) : attemptsKey(emailHash);

        String storedHash = redis.opsForValue().get(codeKey);
        if (storedHash == null || storedHash.isBlank()) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "邮箱验证码不存在或已过期，请重新获取");
        }

        String expectedHash = Hashing.sha256Hex(email + ":" + code);
        if (!constantTimeEquals(storedHash, expectedHash)) {
            Long attempts = redis.opsForValue().increment(attemptsKey);
            if (attempts != null && attempts == 1L) {
                redis.expire(attemptsKey, CODE_TTL);
            }
            if (attempts != null && attempts >= MAX_VERIFY_ATTEMPTS) {
                redis.delete(codeKey);
                redis.delete(attemptsKey);
                throw new ApiException(ErrorCode.VALIDATION_ERROR, "验证码错误次数过多已失效，请重新获取");
            }
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "邮箱验证码不正确");
        }

        // Atomic single-use consume to defend against concurrent replay.
        String consumed = redis.opsForValue().getAndDelete(codeKey);
        redis.delete(attemptsKey);
        if (consumed == null || !constantTimeEquals(consumed, expectedHash)) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "邮箱验证码已失效或已被使用，请重新获取");
        }
    }

    private void enforceHourlySendLimits(String clientIp, String rateLimitNormalizedEmail) {
        if (clientIp != null && !clientIp.isBlank()) {
            incrementWindowOrThrow(
                    "email_code_ip_1h:" + Hashing.sha256Hex(clientIp.trim()),
                    SEND_IP_PER_HOUR,
                    Duration.ofHours(1),
                    "当前 IP 获取验证码过于频繁，请稍后再试");
        }
        if (rateLimitNormalizedEmail != null && !rateLimitNormalizedEmail.isBlank()) {
            incrementWindowOrThrow(
                    "email_code_addr_1h:" + Hashing.sha256Hex(rateLimitNormalizedEmail.trim()),
                    SEND_EMAIL_PER_HOUR,
                    Duration.ofHours(1),
                    "该邮箱获取验证码次数已达上限，请 1 小时后再试");
        }
    }

    private void incrementWindowOrThrow(String suffix, long limit, Duration window, String message) {
        String key = redisKeys.prefix() + "rl:" + suffix;
        Long count = redis.opsForValue().increment(key);
        if (count != null && count == 1L) {
            redis.expire(key, window);
        }
        if (count != null && count > limit) {
            throw new ApiException(ErrorCode.RATE_LIMITED, message);
        }
    }

    private String codeKey(String emailHash) {
        return redisKeys.prefix() + "email_code:reg:" + emailHash;
    }

    private String attemptsKey(String emailHash) {
        return redisKeys.prefix() + "email_code:reg_attempts:" + emailHash;
    }

    private String resetCodeKey(String emailHash) {
        return redisKeys.prefix() + "email_code:pwd:" + emailHash;
    }

    private String resetAttemptsKey(String emailHash) {
        return redisKeys.prefix() + "email_code:pwd_attempts:" + emailHash;
    }

    private static String normalizeEmail(String raw) {
        String trimmed = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        if (!SmtpSettingsService.isValidEmailSyntax(trimmed)) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "valid email address is required");
        }
        return trimmed;
    }

    private static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null) {
            return false;
        }
        return MessageDigest.isEqual(
                a.getBytes(StandardCharsets.UTF_8),
                b.getBytes(StandardCharsets.UTF_8));
    }
}
