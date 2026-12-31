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
    private static final long REGISTER_IP_PER_HOUR = 15L;
    private static final long REGISTER_IP_PER_DAY = 30L;
    private static final long REGISTER_SUBNET_PER_HOUR = 30L;
    private static final long REGISTER_EMAIL_PER_HOUR = 3L;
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
        checkRegister(clientIp, "");
    }

    void checkRegister(String clientIp, String normalizedEmail) {
        acquireIfPresent("auth_register_ip", clientIp, REGISTER_IP_RPM, "too many registration attempts, try again later");
        if (clientIp != null && !clientIp.isBlank()) {
            String ipHash = Hashing.sha256Hex(clientIp.trim());
            incrementWindowOrThrow(
                    "auth_register_ip_1h:" + ipHash,
                    REGISTER_IP_PER_HOUR,
                    Duration.ofHours(1),
                    "too many registration attempts from this IP, try again later");
            incrementWindowOrThrow(
                    "auth_register_ip_24h:" + ipHash,
                    REGISTER_IP_PER_DAY,
                    Duration.ofHours(24),
                    "daily registration limit reached for this IP, try again tomorrow");
            String subnet = extractSubnetPrefix(clientIp.trim());
            if (!subnet.isBlank()) {
                incrementWindowOrThrow(
                        "auth_register_subnet_1h:" + Hashing.sha256Hex(subnet),
                        REGISTER_SUBNET_PER_HOUR,
                        Duration.ofHours(1),
                        "too many registration attempts from this network, try again later");
            }
        }
        if (normalizedEmail != null && !normalizedEmail.isBlank()) {
            incrementWindowOrThrow(
                    "auth_register_email_1h:" + Hashing.sha256Hex(normalizedEmail.trim()),
                    REGISTER_EMAIL_PER_HOUR,
                    Duration.ofHours(1),
                    "too many registration attempts for this email address, try again later");
        }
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

    private void incrementWindowOrThrow(String suffix, long limit, Duration window, String message) {
        if (redis == null || redisKeys == null || limit <= 0) {
            return;
        }
        String key = redisKeys.prefix() + "rl:" + suffix;
        try {
            Long count = redis.opsForValue().increment(key);
            if (count != null && count == 1L) {
                redis.expire(key, window);
            }
            if (count != null && count > limit) {
                throw new ApiException(ErrorCode.RATE_LIMITED, message);
            }
        } catch (ApiException ex) {
            throw ex;
        } catch (RuntimeException ignored) {
            // Fail open on transient Redis outage so legitimate registrations are not blocked by cache blips.
        }
    }

    static String extractSubnetPrefix(String rawIp) {
        if (rawIp == null || rawIp.isBlank()) {
            return "";
        }
        String ip = rawIp.trim();
        // Strip IPv6 zone ID if present (e.g., fe80::1%eth0)
        int pct = ip.indexOf('%');
        if (pct > 0) {
            ip = ip.substring(0, pct);
        }
        // IPv4 /24 prefix
        String[] v4 = ip.split("\\.");
        if (v4.length == 4) {
            return v4[0] + "." + v4[1] + "." + v4[2] + ".0/24";
        }
        // IPv6 /64 prefix (first 4 hextets when expanded/canonical)
        if (ip.contains(":")) {
            String[] parts = ip.split(":");
            if (parts.length >= 4) {
                return parts[0] + ":" + parts[1] + ":" + parts[2] + ":" + parts[3] + "::/64";
            }
        }
        return "";
    }

    private static String normalizeKey(String raw) {
        return raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
    }
}
