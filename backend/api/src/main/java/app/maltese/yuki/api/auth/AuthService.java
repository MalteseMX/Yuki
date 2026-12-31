package app.maltese.yuki.api.auth;

import app.maltese.yuki.api.error.ApiException;
import app.maltese.yuki.api.error.ErrorCode;
import app.maltese.yuki.common.crypto.CredentialCipher;
import app.maltese.yuki.common.crypto.EncryptedSecret;
import app.maltese.yuki.common.crypto.TotpCodec;
import app.maltese.yuki.common.redis.RedisKeys;
import app.maltese.yuki.domain.account.AccountStatus;
import app.maltese.yuki.domain.account.AdminAccount;
import app.maltese.yuki.domain.account.AdminAccountRepository;
import app.maltese.yuki.domain.account.AdminRole;
import app.maltese.yuki.domain.account.AdminSession;
import app.maltese.yuki.domain.account.AdminSessionRepository;
import app.maltese.yuki.domain.account.DevicePlatform;
import app.maltese.yuki.domain.account.NewAdminAccount;
import app.maltese.yuki.domain.account.NewUserAccount;
import app.maltese.yuki.domain.account.UserAccount;
import app.maltese.yuki.domain.account.UserAccountRepository;
import app.maltese.yuki.domain.account.UserDeviceRepository;
import app.maltese.yuki.domain.account.UserSession;
import app.maltese.yuki.domain.account.UserSessionRepository;
import app.maltese.yuki.domain.billing.CreditRepository;
import app.maltese.yuki.domain.llm.RateLimitPort;
import app.maltese.yuki.domain.shared.RawJson;
import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public final class AuthService {

    private static final Duration WS_TICKET_TTL = Duration.ofSeconds(60);
    private static final Duration ADMIN_MFA_CHALLENGE_TTL = Duration.ofMinutes(5);
    private static final SecureRandom RNG = new SecureRandom();

    public record UserView(
            UUID id,
            String email,
            String username,
            String displayName,
            UUID avatarAssetId,
            String status,
            boolean hasPassword,
            boolean emailVerified,
            Instant emailVerifiedAt,
            boolean totpEnabled,
            JsonNode settings,
            Instant createdAt,
            Instant updatedAt
    ) {
        public static UserView from(UserAccount user, ObjectMapper mapper) {
            JsonNode settingsNode;
            try {
                settingsNode = mapper.readTree(user.settingsJson().raw());
            } catch (RuntimeException ex) {
                settingsNode = mapper.createObjectNode();
            }
            return new UserView(
                    user.id(),
                    user.email(),
                    user.username(),
                    user.displayName(),
                    user.avatarAssetId(),
                    user.status().wireValue(),
                    user.hasPassword(),
                    user.isEmailVerified(),
                    user.emailVerifiedAt(),
                    user.totpEnabled(),
                    settingsNode,
                    user.createdAt(),
                    user.updatedAt());
        }
    }

    public record AuthTokensView(
            String accessToken,
            String refreshToken,
            Instant expiresAt,
            UserView user,
            String localDbKey
    ) {
    }

    public record WsTicketView(String ticket, Instant expiresAt) {
    }

    public record UserSessionView(
            UUID id,
            UUID userId,
            String deviceId,
            String deviceName,
            String platform,
            Instant expiresAt,
            Instant lastSeenAt,
            Instant createdAt,
            boolean isCurrent
    ) {
    }

    public record AdminAccountView(
            UUID id,
            String email,
            String displayName,
            String role,
            String status,
            boolean totpEnabled,
            Instant createdAt,
            Instant updatedAt
    ) {
        public static AdminAccountView from(AdminAccount a) {
            return new AdminAccountView(
                    a.id(),
                    a.email(),
                    a.displayName(),
                    a.role().wireValue(),
                    a.status().wireValue(),
                    a.totpEnabled(),
                    a.createdAt(),
                    a.updatedAt());
        }
    }

    public record AdminLoginResult(
            String accessToken,
            boolean mfaRequired,
            String mfaToken,
            AdminAccountView admin
    ) {
    }

    public record AdminSessionView(
            UUID id,
            String deviceName,
            String ipAddress,
            String userAgent,
            Instant expiresAt,
            Instant lastSeenAt,
            Instant createdAt,
            boolean isCurrent
    ) {
    }

    public record TotpSetupView(String secret, String otpAuthUri) {
    }

    private final UserAccountRepository users;
    private final UserSessionRepository sessions;
    private final UserDeviceRepository devices;
    private final AdminAccountRepository admins;
    private final AdminSessionRepository adminSessions;
    private final CreditRepository credits;
    private final PasswordHasher passwordHasher;
    private final JwtService jwtService;
    private final CredentialCipher cipher;
    private final StringRedisTemplate redis;
    private final RedisKeys redisKeys;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final AdminAccountManager adminManager;
    private final AuthRateLimiter authRateLimiter;
    private final AuthSecuritySettingsService securitySettings;
    private final TurnstileVerifier turnstileVerifier;
    private final SmtpSettingsService smtpSettings;
    private final EmailVerificationService emailVerificationService;
    private final boolean registrationEnabled;

    public AuthService(
            UserAccountRepository users,
            UserSessionRepository sessions,
            UserDeviceRepository devices,
            AdminAccountRepository admins,
            CreditRepository credits,
            PasswordHasher passwordHasher,
            JwtService jwtService,
            CredentialCipher cipher,
            StringRedisTemplate redis,
            RedisKeys redisKeys,
            ObjectMapper mapper,
            Clock clock) {
        this(users, sessions, devices, admins, null, credits, passwordHasher, jwtService, cipher, redis, redisKeys, mapper, clock, null, true);
    }

    public AuthService(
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
            Clock clock) {
        this(users, sessions, devices, admins, adminSessions, credits, passwordHasher, jwtService, cipher, redis, redisKeys, mapper, clock, null, true);
    }

    public AuthService(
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
            RateLimitPort rateLimitPort,
            boolean registrationEnabled) {
        this(users, sessions, devices, admins, adminSessions, credits, passwordHasher, jwtService,
                cipher, redis, redisKeys, mapper, clock, rateLimitPort, registrationEnabled, null, null);
    }

    public AuthService(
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
            RateLimitPort rateLimitPort,
            boolean registrationEnabled,
            AuthSecuritySettingsService securitySettings,
            TurnstileVerifier turnstileVerifier) {
        this(users, sessions, devices, admins, adminSessions, credits, passwordHasher, jwtService,
                cipher, redis, redisKeys, mapper, clock, rateLimitPort, registrationEnabled,
                securitySettings, turnstileVerifier, null, null);
    }

    public AuthService(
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
            RateLimitPort rateLimitPort,
            boolean registrationEnabled,
            AuthSecuritySettingsService securitySettings,
            TurnstileVerifier turnstileVerifier,
            SmtpSettingsService smtpSettings,
            EmailVerificationService emailVerificationService) {
        this.users = users;
        this.sessions = sessions;
        this.devices = devices;
        this.admins = admins;
        this.adminSessions = adminSessions;
        this.credits = credits;
        this.passwordHasher = passwordHasher;
        this.jwtService = jwtService;
        this.cipher = cipher;
        this.redis = redis;
        this.redisKeys = redisKeys;
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
        this.clock = clock == null ? Clock.systemUTC() : clock;
        this.adminManager = new AdminAccountManager(
                admins, adminSessions, passwordHasher, jwtService, cipher, this.clock);
        this.authRateLimiter = new AuthRateLimiter(rateLimitPort, redis, redisKeys);
        this.securitySettings = securitySettings;
        this.turnstileVerifier = turnstileVerifier == null ? new TurnstileVerifier(this.mapper) : turnstileVerifier;
        this.smtpSettings = smtpSettings;
        this.emailVerificationService = emailVerificationService;
        this.registrationEnabled = registrationEnabled;
    }

    public AuthSecuritySettingsService.PublicAuthConfigView getPublicAuthConfig() {
        boolean emailVerificationRequired = smtpSettings != null && smtpSettings.isEmailVerificationEffective();
        boolean passwordResetEnabled = smtpSettings != null && smtpSettings.load().isSmtpConfigured();
        if (securitySettings != null) {
            AuthSecuritySettingsService.PublicAuthConfigView base = securitySettings.getPublicConfig();
            return new AuthSecuritySettingsService.PublicAuthConfigView(
                    base.registrationEnabled(),
                    base.turnstileEnabled(),
                    base.turnstileSiteKey(),
                    emailVerificationRequired,
                    passwordResetEnabled);
        }
        return new AuthSecuritySettingsService.PublicAuthConfigView(
                registrationEnabled, false, "", emailVerificationRequired, passwordResetEnabled);
    }

    public EmailVerificationService.SendEmailCodeResult sendRegistrationEmailCode(
            String email,
            String clientIp,
            String turnstileToken) {
        if (emailVerificationService == null) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "当前未开启邮箱验证码注册");
        }
        return emailVerificationService.sendRegistrationCode(email, clientIp, turnstileToken);
    }

    public EmailVerificationService.SendEmailCodeResult requestPasswordReset(
            String email,
            String clientIp,
            String turnstileToken) {
        if (emailVerificationService == null) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "当前站点未配置邮件服务，请联系管理员重置密码");
        }
        return emailVerificationService.sendPasswordResetCode(email, clientIp, turnstileToken);
    }

    public void resetPassword(String email, String code, String newPassword) {
        if (emailVerificationService == null) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "当前站点未配置邮件服务，请联系管理员重置密码");
        }
        if (newPassword == null || newPassword.length() < 8 || newPassword.length() > 128) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "password must be at least 8 characters");
        }
        String normalizedEmail = normalizeEmail(email);
        emailVerificationService.verifyAndConsumePasswordResetCode(normalizedEmail, code);
        UserAccount user = users.findByEmail(normalizedEmail)
                .filter(u -> u.deletedAt() == null)
                .orElseThrow(() -> new ApiException(ErrorCode.VALIDATION_ERROR, "邮箱验证码不存在或已过期，请重新获取"));
        Instant now = clock.instant();
        users.updatePasswordHash(user.id(), passwordHasher.hash(newPassword));
        if (!user.isEmailVerified()) {
            users.markEmailVerified(user.id(), now);
        }
        sessions.revokeAllForUser(user.id(), now);
    }

    public AuthTokensView register(
            String email,
            String username,
            String password,
            String displayName,
            String timezone,
            String deviceId,
            String deviceName,
            String platform) {
        return register(email, username, password, displayName, timezone, deviceId, deviceName, platform, "");
    }

    public AuthTokensView register(
            String email,
            String username,
            String password,
            String displayName,
            String timezone,
            String deviceId,
            String deviceName,
            String platform,
            String clientIp) {
        return register(email, username, password, displayName, timezone, deviceId, deviceName, platform, clientIp, null);
    }

    public AuthTokensView register(
            String email,
            String username,
            String password,
            String displayName,
            String timezone,
            String deviceId,
            String deviceName,
            String platform,
            String clientIp,
            String turnstileToken) {
        return register(email, username, password, displayName, timezone, deviceId, deviceName, platform,
                clientIp, turnstileToken, null);
    }

    public AuthTokensView register(
            String email,
            String username,
            String password,
            String displayName,
            String timezone,
            String deviceId,
            String deviceName,
            String platform,
            String clientIp,
            String turnstileToken,
            String emailVerificationCode) {
        AuthSecuritySettingsService.AuthSecuritySettings sec = securitySettings != null
                ? securitySettings.load()
                : new AuthSecuritySettingsService.AuthSecuritySettings(
                registrationEnabled, false, "", "", "v1", "", List.of(), false);
        if (!sec.registrationEnabled()) {
            throw new ApiException(ErrorCode.FORBIDDEN, "public registration is disabled");
        }
        String normalizedEmail = normalizeEmail(email);
        if (sec.blockDisposableEmails() && EmailHygiene.isDisposableEmail(normalizedEmail)) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "disposable email addresses are not allowed");
        }
        authRateLimiter.checkRegister(clientIp, EmailHygiene.normalizeForRateLimit(normalizedEmail));

        String normalizedUsername = normalizeUsername(username, normalizedEmail);
        if (password == null || password.length() < 8) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "password must be at least 8 characters");
        }
        if (users.findByEmail(normalizedEmail).isPresent()) {
            throw new ApiException(ErrorCode.CONFLICT, "email already exists");
        }
        if (users.findByUsername(normalizedUsername).isPresent()) {
            throw new ApiException(ErrorCode.CONFLICT, "username already exists");
        }

        boolean requireEmailCode = smtpSettings != null && smtpSettings.isEmailVerificationEffective();
        if (requireEmailCode) {
            if (emailVerificationService == null) {
                throw new ApiException(ErrorCode.INTERNAL_ERROR, "email verification service unavailable");
            }
            // Turnstile was already enforced when issuing the email code; verify & consume single-use code here.
            emailVerificationService.verifyAndConsumeRegistrationCode(normalizedEmail, emailVerificationCode);
        } else if (sec.turnstileEnabled()) {
            String secret = securitySettings.decryptTurnstileSecret(sec);
            turnstileVerifier.verify(secret, turnstileToken, clientIp, "register", sec.turnstileAllowedHostnames());
        }

        String rawLocalKey = generateLocalDbKeyHex();
        String encryptedLocalKey = encryptLocalKey(rawLocalKey);
        Map<String, Object> settings = new LinkedHashMap<>();
        settings.put("timezone", (timezone == null || timezone.isBlank()) ? "UTC" : timezone.trim());
        settings.put("locale", "zh-CN");
        settings.put("onboardingCompleted", false);
        settings.put("proactiveEnabled", true);

        UserAccount created = users.create(new NewUserAccount(
                normalizedEmail,
                normalizedUsername,
                passwordHasher.hash(password),
                (displayName == null || displayName.isBlank()) ? normalizedUsername : displayName.trim(),
                encryptedLocalKey,
                new RawJson(mapper.writeValueAsString(settings))));
        if (requireEmailCode) {
            Instant verifiedAt = clock.instant();
            users.markEmailVerified(created.id(), verifiedAt);
            created = new UserAccount(
                    created.id(),
                    created.email(),
                    created.username(),
                    created.passwordHash(),
                    created.displayName(),
                    created.avatarAssetId(),
                    created.status(),
                    verifiedAt,
                    created.totpSecretEnc(),
                    created.totpEnabled(),
                    created.localDbKeyEnc(),
                    created.settingsJson(),
                    created.createdAt(),
                    verifiedAt,
                    created.deletedAt());
        }
        credits.ensureAccount(created.id());
        return issueSession(created, rawLocalKey, deviceId, deviceName, parsePlatform(platform));
    }

    public AuthTokensView login(
            String identifier,
            String password,
            String deviceId,
            String deviceName,
            String platform) {
        return login(identifier, password, deviceId, deviceName, platform, "");
    }

    public AuthTokensView login(
            String identifier,
            String password,
            String deviceId,
            String deviceName,
            String platform,
            String clientIp) {
        authRateLimiter.checkUserLogin(clientIp, identifier);
        if (identifier == null || identifier.isBlank() || password == null || password.isBlank()) {
            throw new ApiException(ErrorCode.UNAUTHORIZED, "invalid credentials");
        }
        UserAccount user = users.findByIdentifier(identifier.trim().toLowerCase(Locale.ROOT))
                .orElseThrow(() -> new ApiException(ErrorCode.UNAUTHORIZED, "invalid credentials"));
        if (user.status() != AccountStatus.ACTIVE || user.deletedAt() != null) {
            throw new ApiException(ErrorCode.FORBIDDEN, "account is suspended");
        }
        if (!passwordHasher.verify(password, user.passwordHash())) {
            throw new ApiException(ErrorCode.UNAUTHORIZED, "invalid credentials");
        }
        String localKey = decryptLocalKey(user.localDbKeyEnc());
        return issueSession(user, localKey, deviceId, deviceName, parsePlatform(platform));
    }

    public AuthTokensView refresh(
            String refreshToken,
            String deviceId,
            String deviceName,
            String platform) {
        return refresh(refreshToken, deviceId, deviceName, platform, "");
    }

    public AuthTokensView refresh(
            String refreshToken,
            String deviceId,
            String deviceName,
            String platform,
            String clientIp) {
        authRateLimiter.checkRefresh(clientIp);
        if (refreshToken == null || refreshToken.isBlank()) {
            throw new ApiException(ErrorCode.UNAUTHORIZED, "missing refresh token");
        }
        String hash = jwtService.sha256Hex(refreshToken.trim());
        UserSession session = sessions.findByRefreshTokenHash(hash)
                .orElseThrow(() -> new ApiException(ErrorCode.UNAUTHORIZED, "invalid refresh token"));
        Instant now = clock.instant();
        if (!session.isActive(now)) {
            throw new ApiException(ErrorCode.UNAUTHORIZED, "refresh token expired or revoked");
        }
        UserAccount user = users.findById(session.userId())
                .orElseThrow(() -> new ApiException(ErrorCode.UNAUTHORIZED, "user not found"));
        if (user.status() != AccountStatus.ACTIVE || user.deletedAt() != null) {
            throw new ApiException(ErrorCode.FORBIDDEN, "account is suspended");
        }
        sessions.revoke(session.id(), now);
        String effectiveDeviceId = (deviceId == null || deviceId.isBlank()) ? session.deviceId() : deviceId;
        String effectiveDeviceName = (deviceName == null || deviceName.isBlank()) ? session.deviceName() : deviceName;
        DevicePlatform effectivePlatform = (platform == null || platform.isBlank())
                ? session.platform()
                : parsePlatform(platform);
        String localKey = decryptLocalKey(user.localDbKeyEnc());
        return issueSession(user, localKey, effectiveDeviceId, effectiveDeviceName, effectivePlatform);
    }

    public void logout(AuthPrincipal principal) {
        if (principal.sessionId() != null) {
            sessions.revoke(principal.sessionId(), clock.instant());
        }
    }

    public String getLocalDbKey(UUID userId) {
        UserAccount user = getUser(userId);
        return decryptLocalKey(user.localDbKeyEnc());
    }

    public WsTicketView issueWsTicket(UUID userId) {
        if (redis == null || redisKeys == null) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR, "websocket ticket store unavailable");
        }
        byte[] bytes = new byte[32];
        RNG.nextBytes(bytes);
        String ticket = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        redis.opsForValue().set(redisKeys.wsTicket(ticket), userId.toString(), WS_TICKET_TTL);
        return new WsTicketView(ticket, clock.instant().plus(WS_TICKET_TTL));
    }

    public Optional<UUID> consumeWsTicket(String ticket) {
        if (redis == null || redisKeys == null || ticket == null || ticket.isBlank()) {
            return Optional.empty();
        }
        try {
            String userIdRaw = redis.opsForValue().getAndDelete(redisKeys.wsTicket(ticket.trim()));
            if (userIdRaw == null || userIdRaw.isBlank()) {
                return Optional.empty();
            }
            return Optional.of(UUID.fromString(userIdRaw));
        } catch (RuntimeException ex) {
            return Optional.empty();
        }
    }

    public List<UserSessionView> listSessions(UUID userId, UUID currentSessionId) {
        return sessions.listActiveByUser(userId, clock.instant()).stream()
                .map(s -> new UserSessionView(
                        s.id(),
                        s.userId(),
                        s.deviceId(),
                        s.deviceName(),
                        s.platform().wireValue(),
                        s.expiresAt(),
                        s.lastSeenAt(),
                        s.createdAt(),
                        s.id().equals(currentSessionId)))
                .toList();
    }

    public void revokeSession(UUID userId, UUID sessionId) {
        UserSession session = sessions.findById(sessionId)
                .filter(s -> s.userId().equals(userId))
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "session not found"));
        sessions.revoke(session.id(), clock.instant());
    }

    public void revokeOtherSessions(UUID userId, UUID currentSessionId) {
        if (currentSessionId == null) {
            return;
        }
        sessions.revokeOthers(userId, currentSessionId, clock.instant());
    }

    public UserView updateMe(UUID userId, String displayName, UUID avatarAssetId, JsonNode settings) {
        UserAccount existing = getUser(userId);
        String nextDisplayName = displayName == null ? existing.displayName() : displayName.trim();
        UUID nextAvatar = avatarAssetId == null ? existing.avatarAssetId() : avatarAssetId;
        RawJson nextSettings = settings == null
                ? existing.settingsJson()
                : new RawJson(mapper.writeValueAsString(settings));
        UserAccount updated = users.updateProfile(userId, nextDisplayName, nextAvatar, nextSettings)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "user not found"));
        return UserView.from(updated, mapper);
    }

    public void changePassword(UUID userId, String currentPassword, String newPassword) {
        if (newPassword == null || newPassword.length() < 8) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "password must be at least 8 characters");
        }
        UserAccount user = getUser(userId);
        if (user.hasPassword() && !passwordHasher.verify(currentPassword, user.passwordHash())) {
            throw new ApiException(ErrorCode.UNAUTHORIZED, "current password is incorrect");
        }
        users.updatePasswordHash(userId, passwordHasher.hash(newPassword));
    }

    public void deleteAccount(UUID userId, String password, String confirmation) {
        if (!"DELETE".equals(confirmation)) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "confirmation must be DELETE");
        }
        UserAccount user = getUser(userId);
        if (user.hasPassword() && (password == null || !passwordHasher.verify(password, user.passwordHash()))) {
            throw new ApiException(ErrorCode.UNAUTHORIZED, "invalid password");
        }
        Instant now = clock.instant();
        users.softDelete(userId, now);
        sessions.revokeAllForUser(userId, now);
    }

    public void upsertPushToken(UUID userId, String deviceId, String platform, String pushToken) {
        if (devices == null) {
            return;
        }
        devices.upsertPushToken(userId, deviceId, parsePlatform(platform), pushToken);
    }

    public String loginAdmin(String email, String password) {
        return adminManager.loginAdmin(email, password);
    }

    public AdminLoginResult loginAdminWithSession(
            String email,
            String password,
            String deviceName,
            String ipAddress,
            String userAgent) {
        authRateLimiter.checkAdminLogin(ipAddress, email);
        return adminManager.loginAdminWithSession(email, password, deviceName, ipAddress, userAgent);
    }

    public AdminLoginResult verifyAdminMfa(
            String mfaToken,
            String code,
            String deviceName,
            String ipAddress,
            String userAgent) {
        authRateLimiter.checkAdminMfaAttempt(ipAddress, mfaToken);
        AdminLoginResult result = adminManager.verifyAdminMfa(mfaToken, code, deviceName, ipAddress, userAgent);
        authRateLimiter.markAdminMfaConsumed(mfaToken);
        return result;
    }

    public AdminAccountView getAdminProfile(UUID adminId) {
        return adminManager.getAdminProfile(adminId);
    }

    public void changeAdminPassword(UUID adminId, UUID currentSessionId, String currentPassword, String newPassword) {
        adminManager.changeAdminPassword(adminId, currentSessionId, currentPassword, newPassword);
    }

    public TotpSetupView setupAdminTotp(UUID adminId) {
        return adminManager.setupAdminTotp(adminId);
    }

    public List<String> enableAdminTotp(UUID adminId, String code) {
        return adminManager.enableAdminTotp(adminId, code);
    }

    public void disableAdminTotp(UUID adminId, String password, String code) {
        adminManager.disableAdminTotp(adminId, password, code);
    }

    public List<AdminSessionView> listAdminSessions(UUID adminId, UUID currentSessionId) {
        return adminManager.listAdminSessions(adminId, currentSessionId);
    }

    public void revokeAdminSession(UUID adminId, UUID sessionId) {
        adminManager.revokeAdminSession(adminId, sessionId);
    }

    public List<AdminAccountView> listAdmins(String query, int limit, int offset) {
        return adminManager.listAdmins(query, limit, offset);
    }

    public AdminAccountView createAdminAccount(String email, String password, String displayName, String roleRaw) {
        return adminManager.createAdminAccount(email, password, displayName, roleRaw);
    }

    public AdminAccountView updateAdminAccount(
            UUID actorAdminId,
            UUID targetAdminId,
            String displayName,
            String roleRaw,
            String statusRaw) {
        return adminManager.updateAdminAccount(actorAdminId, targetAdminId, displayName, roleRaw, statusRaw);
    }

    public void bootstrapAdminIfEmpty(String email, String password) {
        adminManager.bootstrapAdminIfEmpty(email, password);
    }

    public UserAccount getUser(UUID userId) {
        return users.findById(userId)
                .filter(u -> u.deletedAt() == null)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "user not found"));
    }

    public UserView getUserView(UUID userId) {
        return UserView.from(getUser(userId), mapper);
    }

    public AuthPrincipal authenticateBearer(String authorizationHeader) {
        if (authorizationHeader == null || !authorizationHeader.startsWith("Bearer ")) {
            throw new ApiException(ErrorCode.UNAUTHORIZED, "missing bearer authorization header");
        }
        AuthPrincipal principal = jwtService.verifyAccessToken(authorizationHeader.substring(7));
        if ("admin_mfa".equals(principal.role())) {
            throw new ApiException(ErrorCode.UNAUTHORIZED, "mfa verification required");
        }
        if (principal.admin()) {
            if (principal.sessionId() != null && adminSessions != null) {
                AdminSession session = adminSessions.findById(principal.sessionId())
                        .orElseThrow(() -> new ApiException(ErrorCode.UNAUTHORIZED, "admin session not found"));
                if (!session.isActive(clock.instant())) {
                    throw new ApiException(ErrorCode.UNAUTHORIZED, "admin session revoked or expired");
                }
            }
            return principal;
        }
        if (principal.sessionId() != null) {
            UserSession session = sessions.findById(principal.sessionId())
                    .orElseThrow(() -> new ApiException(ErrorCode.UNAUTHORIZED, "session not found"));
            if (!session.isActive(clock.instant())) {
                throw new ApiException(ErrorCode.UNAUTHORIZED, "session revoked or expired");
            }
        }
        return principal;
    }

    public AuthPrincipal requireAdmin(String authorizationHeader) {
        AuthPrincipal principal = authenticateBearer(authorizationHeader);
        if (!principal.admin()) {
            throw new ApiException(ErrorCode.FORBIDDEN, "admin privileges required");
        }
        return principal;
    }

    public AuthPrincipal requireAdminWrite(String authorizationHeader) {
        AuthPrincipal principal = requireAdmin(authorizationHeader);
        if (AdminRole.AUDITOR.wireValue().equals(principal.role())) {
            throw new ApiException(ErrorCode.FORBIDDEN, "auditor role is read-only");
        }
        return principal;
    }

    public AuthPrincipal requireSuperAdmin(String authorizationHeader) {
        AuthPrincipal principal = requireAdmin(authorizationHeader);
        if (!AdminRole.SUPER_ADMIN.wireValue().equals(principal.role())) {
            throw new ApiException(ErrorCode.FORBIDDEN, "super admin privileges required");
        }
        return principal;
    }

    private AuthTokensView issueSession(
            UserAccount user,
            String localDbKey,
            String deviceId,
            String deviceName,
            DevicePlatform platform) {
        String refreshToken = jwtService.generateRefreshToken();
        Instant now = clock.instant();
        Instant refreshExpiresAt = now.plus(jwtService.refreshTtl());
        UserSession session = sessions.create(
                user.id(),
                jwtService.sha256Hex(refreshToken),
                deviceId == null ? "" : deviceId.trim(),
                deviceName == null ? "Yuki Client" : deviceName.trim(),
                platform,
                refreshExpiresAt);
        String accessToken = jwtService.issueAccessToken(
                new AuthPrincipal(user.id(), session.id(), user.email(), false, "user"));
        return new AuthTokensView(
                accessToken,
                refreshToken,
                now.plus(jwtService.accessTtl()),
                UserView.from(user, mapper),
                localDbKey);
    }

    private String encryptLocalKey(String hexKey) {
        if (cipher == null) {
            return hexKey;
        }
        EncryptedSecret enc = cipher.encrypt(hexKey);
        return enc.keyVersion() + ":" + enc.ciphertext();
    }

    private String decryptLocalKey(String stored) {
        if (stored == null || stored.isBlank()) {
            return generateLocalDbKeyHex();
        }
        if (cipher == null) {
            return stored;
        }
        int sep = stored.indexOf(':');
        if (sep > 0) {
            return cipher.decrypt(new EncryptedSecret(stored.substring(sep + 1), stored.substring(0, sep)));
        }
        return cipher.decrypt(new EncryptedSecret(stored, "v1"));
    }

    private static String generateLocalDbKeyHex() {
        byte[] key = new byte[32];
        RNG.nextBytes(key);
        return HexFormat.of().formatHex(key);
    }

    private static DevicePlatform parsePlatform(String raw) {
        if (raw == null || raw.isBlank()) {
            return DevicePlatform.WEB;
        }
        try {
            return DevicePlatform.fromWire(raw.trim().toLowerCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return DevicePlatform.WEB;
        }
    }

    private static String normalizeEmail(String email) {
        if (email == null || !email.contains("@")) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "valid email address is required");
        }
        return email.trim().toLowerCase(Locale.ROOT);
    }

    private static String normalizeUsername(String username, String email) {
        String candidate = (username == null || username.isBlank())
                ? email.substring(0, email.indexOf('@'))
                : username.trim().toLowerCase(Locale.ROOT);
        if (candidate.length() < 3 || candidate.length() > 32) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "username must be between 3 and 32 characters");
        }
        return candidate;
    }
}
