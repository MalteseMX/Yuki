package app.maltese.yuki.api.auth;

import app.maltese.yuki.api.error.ApiException;
import app.maltese.yuki.api.error.ErrorCode;
import app.maltese.yuki.domain.account.AccountStatus;
import app.maltese.yuki.domain.account.AdminAccount;
import app.maltese.yuki.domain.account.AdminAccountRepository;
import app.maltese.yuki.domain.account.AdminRole;
import app.maltese.yuki.domain.account.NewAdminAccount;
import app.maltese.yuki.domain.account.NewUserAccount;
import app.maltese.yuki.domain.account.UserAccount;
import app.maltese.yuki.domain.account.UserAccountRepository;
import app.maltese.yuki.domain.account.UserSession;
import app.maltese.yuki.domain.account.UserSessionRepository;
import app.maltese.yuki.domain.billing.CreditRepository;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

public final class AuthService {

    public record TokenPair(String accessToken, String refreshToken, UUID userId, String email, String displayName) {
    }

    private final UserAccountRepository users;
    private final UserSessionRepository sessions;
    private final AdminAccountRepository admins;
    private final CreditRepository credits;
    private final PasswordHasher passwordHasher;
    private final JwtService jwtService;
    private final Clock clock;

    public AuthService(
            UserAccountRepository users,
            UserSessionRepository sessions,
            AdminAccountRepository admins,
            CreditRepository credits,
            PasswordHasher passwordHasher,
            JwtService jwtService,
            Clock clock) {
        this.users = users;
        this.sessions = sessions;
        this.admins = admins;
        this.credits = credits;
        this.passwordHasher = passwordHasher;
        this.jwtService = jwtService;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    public TokenPair register(String email, String password, String displayName, String timezone, String deviceInfo) {
        String normalizedEmail = normalizeEmail(email);
        if (users.findByEmail(normalizedEmail).isPresent()) {
            throw new ApiException(ErrorCode.CONFLICT, "email is already registered");
        }
        String hash = passwordHasher.hash(password);
        UserAccount created = users.create(new NewUserAccount(normalizedEmail, hash, displayName, timezone));
        credits.ensureAccount(created.id());
        return issueSession(created, deviceInfo);
    }

    public TokenPair login(String email, String password, String deviceInfo) {
        String normalizedEmail = normalizeEmail(email);
        UserAccount user = users.findByEmail(normalizedEmail)
                .orElseThrow(() -> new ApiException(ErrorCode.UNAUTHORIZED, "invalid email or password"));
        if (user.status() != AccountStatus.ACTIVE) {
            throw new ApiException(ErrorCode.FORBIDDEN, "account is suspended");
        }
        if (!passwordHasher.verify(password, user.passwordHash())) {
            throw new ApiException(ErrorCode.UNAUTHORIZED, "invalid email or password");
        }
        return issueSession(user, deviceInfo);
    }

    public TokenPair refresh(String refreshToken, String deviceInfo) {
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
        if (user.status() != AccountStatus.ACTIVE) {
            throw new ApiException(ErrorCode.FORBIDDEN, "account is suspended");
        }
        sessions.revoke(session.id(), now);
        return issueSession(user, deviceInfo);
    }

    public void logout(AuthPrincipal principal) {
        if (principal.sessionId() != null) {
            sessions.revoke(principal.sessionId(), clock.instant());
        }
    }

    public String loginAdmin(String email, String password) {
        String normalizedEmail = normalizeEmail(email);
        AdminAccount admin = admins.findByEmail(normalizedEmail)
                .orElseThrow(() -> new ApiException(ErrorCode.UNAUTHORIZED, "invalid admin credentials"));
        if (admin.status() != AccountStatus.ACTIVE || !passwordHasher.verify(password, admin.passwordHash())) {
            throw new ApiException(ErrorCode.UNAUTHORIZED, "invalid admin credentials");
        }
        return jwtService.issueAccessToken(
                new AuthPrincipal(admin.id(), null, admin.email(), true, admin.role().wireValue()));
    }

    public void bootstrapAdminIfEmpty(String email, String password) {
        if (email == null || email.isBlank() || password == null || password.length() < 8) {
            return;
        }
        if (admins.countAll() == 0) {
            admins.create(new NewAdminAccount(
                    normalizeEmail(email),
                    passwordHasher.hash(password),
                    "Bootstrap Admin",
                    AdminRole.SUPER_ADMIN));
        }
    }

    public UserAccount getUser(UUID userId) {
        return users.findById(userId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "user not found"));
    }

    public AuthPrincipal authenticateBearer(String authorizationHeader) {
        if (authorizationHeader == null || !authorizationHeader.startsWith("Bearer ")) {
            throw new ApiException(ErrorCode.UNAUTHORIZED, "missing bearer authorization header");
        }
        AuthPrincipal principal = jwtService.verifyAccessToken(authorizationHeader.substring(7));
        if (!principal.admin() && principal.sessionId() != null) {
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

    private TokenPair issueSession(UserAccount user, String deviceInfo) {
        String refreshToken = jwtService.generateRefreshToken();
        Instant expiresAt = clock.instant().plus(jwtService.refreshTtl());
        UserSession session = sessions.create(user.id(), jwtService.sha256Hex(refreshToken), deviceInfo, expiresAt);
        String accessToken = jwtService.issueAccessToken(
                new AuthPrincipal(user.id(), session.id(), user.email(), false, "user"));
        return new TokenPair(accessToken, refreshToken, user.id(), user.email(), user.displayName());
    }

    private static String normalizeEmail(String email) {
        if (email == null || !email.contains("@")) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "invalid email address");
        }
        return email.trim().toLowerCase();
    }
}
