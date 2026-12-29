package app.maltese.yuki.api.auth;

import app.maltese.yuki.api.error.ApiException;
import app.maltese.yuki.api.error.ErrorCode;
import app.maltese.yuki.common.crypto.Hashing;
import app.maltese.yuki.common.redis.RedisKeys;
import app.maltese.yuki.domain.llm.RateLimitPort;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.util.Locale;

/**
 * Redis-backed brute-force protection for public auth endpoints and single-use admin MFA challenges.
 */
final class AuthRateLimiter {

    private static final int REGISTER_IP_RPM = 5;
    private static final int LOGIN_IP_RPM = 15;
    private static final int LOGIN_ACCOUNT_RPM = 10;
    private static final int REFRESH_IP_RPM = 30;
    private static final int ADMIN_LOGIN_IP_RPM = 10;
    private static final int ADMIN_LOGIN_ACCOUNT_RPM = 6;
    private static final int ADMIN_MFA_IP_RPM = 10;
    private static final int MAX_MFA_ATTEMPTS_PER_TOKEN = 5;
    private static final Duration MFA_CHALLENGE_TTL = Duration.ofMinutes(5);

    private final RateLimitPort rateLimiter;
    private final StringRedisTemplate redis;
    private final RedisKeys redisKeys;

    AuthRateLimiter(RateLimitPort rateLimiter, StringRedisTemplate redis, RedisKeys redisKeys) {
        this.rateLimiter = rateLimiter;
        this.redis = redis;
        this.redisKeys = redisKeys;
    }

    void checkRegister(String clientIp) {
        acquireIfPresent("auth_register_ip", clientIp, REGISTER_IP_RPM, "too many registration attempts, try again later");
    }

    void checkUserLogin(String clientIp, String identifier) {
        acquireIfPresent("auth_login_ip", clientIp, LOGIN_IP_RPM, "too many login attempts, try again later");
        acquireIfPresent("auth_login_id", normalizeKey(identifier), LOGIN_ACCOUNT_RPM, "too many login attempts for this account, try again later");
    }

    void checkRefresh(String clientIp) {
        acquireIfPresent("auth_refresh_ip", clientIp, REFRESH_IP_RPM, "too many token refresh attempts, try again later");
    }

    void checkAdminLogin(String clientIp, String email) {
        acquireIfPresent("auth_admin_login_ip", clientIp, ADMIN_LOGIN_IP_RPM, "too many admin login attempts, try again later");
        acquireIfPresent("auth_admin_login_id", normalizeKey(email), ADMIN_LOGIN_ACCOUNT_RPM, "too many admin login attempts for this account, try again later");
    }

    void checkAdminMfaAttempt(String clientIp, String mfaToken) {
        acquireIfPresent("auth_admin_mfa_ip", clientIp, ADMIN_MFA_IP_RPM, "too many MFA attempts, try again later");
        if (redis == null || redisKeys == null || mfaToken == null || mfaToken.isBlank()) {
            return;
        }
        String tokenHash = Hashing.sha256Hex(mfaToken.trim());
        try {
            if (Boolean.TRUE.equals(redis.hasKey(redisKeys.adminMfaConsumed(tokenHash)))) {
                throw new ApiException(ErrorCode.UNAUTHORIZED, "mfa challenge token already used");
            }
            String attemptsKey = redisKeys.adminMfaAttempts(tokenHash);
            Long attempts = redis.opsForValue().increment(attemptsKey);
            if (attempts != null && attempts == 1L) {
                redis.expire(attemptsKey, MFA_CHALLENGE_TTL);
            }
            if (attempts != null && attempts > MAX_MFA_ATTEMPTS_PER_TOKEN) {
                throw new ApiException(ErrorCode.RATE_LIMITED, "too many failed MFA verification attempts; please log in again");
            }
        } catch (ApiException ex) {
            throw ex;
        } catch (RuntimeException ignored) {
            // Do not break auth on transient Redis hiccup; JWT expiry still bounds challenge lifetime.
        }
    }

    void markAdminMfaConsumed(String mfaToken) {
        if (redis == null || redisKeys == null || mfaToken == null || mfaToken.isBlank()) {
            return;
        }
        String tokenHash = Hashing.sha256Hex(mfaToken.trim());
        try {
            redis.opsForValue().set(redisKeys.adminMfaConsumed(tokenHash), "1", MFA_CHALLENGE_TTL);
        } catch (RuntimeException ignored) {
            // best effort
        }
    }

    private void acquireIfPresent(String scope, String rawId, int rpmLimit, String message) {
        if (rateLimiter == null || rawId == null || rawId.isBlank()) {
            return;
        }
        String hashed = Hashing.sha256Hex(rawId.trim());
        RateLimitPort.LimitDecision decision = rateLimiter.tryAcquire(scope, hashed, rpmLimit, 0L, 0L);
        if (!decision.allowed()) {
            throw new ApiException(ErrorCode.RATE_LIMITED, message);
        }
    }

    private static String normalizeKey(String raw) {
        return raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
    }
}
