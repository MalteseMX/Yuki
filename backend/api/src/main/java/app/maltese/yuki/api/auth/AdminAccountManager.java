package app.maltese.yuki.api.auth;

import app.maltese.yuki.api.error.ApiException;
import app.maltese.yuki.api.error.ErrorCode;
import app.maltese.yuki.common.crypto.CredentialCipher;
import app.maltese.yuki.domain.account.AccountStatus;
import app.maltese.yuki.domain.account.AdminAccount;
import app.maltese.yuki.domain.account.AdminAccountRepository;
import app.maltese.yuki.domain.account.AdminRole;
import app.maltese.yuki.domain.account.AdminSession;
import app.maltese.yuki.domain.account.AdminSessionRepository;
import app.maltese.yuki.domain.account.NewAdminAccount;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Handles admin authentication, MFA challenge verification, session lifecycle, and admin account management.
 */
final class AdminAccountManager {

    private static final Duration ADMIN_MFA_CHALLENGE_TTL = Duration.ofMinutes(5);

    private final AdminAccountRepository admins;
    private final AdminSessionRepository adminSessions;
    private final PasswordHasher passwordHasher;
    private final JwtService jwtService;
    private final CredentialCipher cipher;
    private final Clock clock;

    AdminAccountManager(
            AdminAccountRepository admins,
            AdminSessionRepository adminSessions,
            PasswordHasher passwordHasher,
            JwtService jwtService,
            CredentialCipher cipher,
            Clock clock) {
        this.admins = admins;
        this.adminSessions = adminSessions;
        this.passwordHasher = passwordHasher;
        this.jwtService = jwtService;
        this.cipher = cipher;
        this.clock = clock;
    }

    String loginAdmin(String email, String password) {
        AuthService.AdminLoginResult result = loginAdminWithSession(email, password, "Admin Console", "", "");
        if (result.mfaRequired()) {
            throw new ApiException(ErrorCode.UNAUTHORIZED, "mfa verification required");
        }
        return result.accessToken();
    }

    AuthService.AdminLoginResult loginAdminWithSession(
            String email,
            String password,
            String deviceName,
            String ipAddress,
            String userAgent) {
        String normalizedEmail = normalizeEmail(email);
        AdminAccount admin = admins.findByEmail(normalizedEmail)
                .orElseThrow(() -> new ApiException(ErrorCode.UNAUTHORIZED, "invalid admin credentials"));
        if (admin.status() != AccountStatus.ACTIVE || !passwordHasher.verify(password, admin.passwordHash())) {
            throw new ApiException(ErrorCode.UNAUTHORIZED, "invalid admin credentials");
        }
        if (admin.totpEnabled()) {
            String mfaToken = jwtService.issueAccessToken(
                    new AuthPrincipal(admin.id(), null, admin.email(), false, "admin_mfa"),
                    ADMIN_MFA_CHALLENGE_TTL);
            return new AuthService.AdminLoginResult(null, true, mfaToken, AuthService.AdminAccountView.from(admin));
        }
        return issueAdminSession(admin, deviceName, ipAddress, userAgent);
    }

    AuthService.AdminLoginResult verifyAdminMfa(
            String mfaToken,
            String code,
            String deviceName,
            String ipAddress,
            String userAgent) {
        if (mfaToken == null || mfaToken.isBlank() || code == null || code.isBlank()) {
            throw new ApiException(ErrorCode.UNAUTHORIZED, "mfa token and verification code are required");
        }
        AuthPrincipal pending = jwtService.verifyAccessToken(mfaToken.trim());
        if (!"admin_mfa".equals(pending.role())) {
            throw new ApiException(ErrorCode.UNAUTHORIZED, "invalid mfa challenge token");
        }
        AdminAccount admin = admins.findById(pending.subjectId())
                .orElseThrow(() -> new ApiException(ErrorCode.UNAUTHORIZED, "admin account not found"));
        if (admin.status() != AccountStatus.ACTIVE || !admin.totpEnabled()) {
            throw new ApiException(ErrorCode.UNAUTHORIZED, "admin account is unavailable");
        }
        if (!totpManager().verifyTotpOrRecovery(admin, code)) {
            throw new ApiException(ErrorCode.UNAUTHORIZED, "invalid verification code");
        }
        return issueAdminSession(admin, deviceName, ipAddress, userAgent);
    }

    AuthService.AdminAccountView getAdminProfile(UUID adminId) {
        AdminAccount admin = admins.findById(adminId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "admin account not found"));
        return AuthService.AdminAccountView.from(admin);
    }

    void changeAdminPassword(UUID adminId, UUID currentSessionId, String currentPassword, String newPassword) {
        if (newPassword == null || newPassword.length() < 8) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "password must be at least 8 characters");
        }
        AdminAccount admin = admins.findById(adminId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "admin account not found"));
        if (currentPassword == null || !passwordHasher.verify(currentPassword, admin.passwordHash())) {
            throw new ApiException(ErrorCode.UNAUTHORIZED, "current password is incorrect");
        }
        admins.updatePasswordHash(adminId, passwordHasher.hash(newPassword));
        if (adminSessions != null) {
            adminSessions.revokeOthers(adminId, currentSessionId, clock.instant());
        }
    }

    AuthService.TotpSetupView setupAdminTotp(UUID adminId) {
        return totpManager().setup(adminId);
    }

    List<String> enableAdminTotp(UUID adminId, String code) {
        return totpManager().enable(adminId, code);
    }

    void disableAdminTotp(UUID adminId, String password, String code) {
        totpManager().disable(adminId, password, code);
    }

    List<AuthService.AdminSessionView> listAdminSessions(UUID adminId, UUID currentSessionId) {
        if (adminSessions == null) {
            return List.of();
        }
        return adminSessions.listActiveByAdmin(adminId, clock.instant()).stream()
                .map(s -> new AuthService.AdminSessionView(
                        s.id(),
                        s.deviceName(),
                        s.ipAddress(),
                        s.userAgent(),
                        s.expiresAt(),
                        s.lastSeenAt(),
                        s.createdAt(),
                        s.id().equals(currentSessionId)))
                .toList();
    }

    void revokeAdminSession(UUID adminId, UUID sessionId) {
        if (adminSessions == null) {
            return;
        }
        AdminSession session = adminSessions.findById(sessionId)
                .filter(s -> s.adminId().equals(adminId))
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "session not found"));
        adminSessions.revoke(session.id(), clock.instant());
    }

    List<AuthService.AdminAccountView> listAdmins(String query, int limit, int offset) {
        return admins.listAll(query, limit, offset).stream()
                .map(AuthService.AdminAccountView::from)
                .toList();
    }

    AuthService.AdminAccountView createAdminAccount(
            String email, String password, String displayName, String roleRaw) {
        String normalizedEmail = normalizeEmail(email);
        if (password == null || password.length() < 8) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "password must be at least 8 characters");
        }
        if (admins.findByEmail(normalizedEmail).isPresent()) {
            throw new ApiException(ErrorCode.CONFLICT, "admin email already exists");
        }
        AdminRole role = parseAdminRole(roleRaw);
        AdminAccount created = admins.create(new NewAdminAccount(
                normalizedEmail,
                passwordHasher.hash(password),
                (displayName == null || displayName.isBlank())
                        ? normalizedEmail.substring(0, normalizedEmail.indexOf('@'))
                        : displayName.trim(),
                role));
        return AuthService.AdminAccountView.from(created);
    }

    AuthService.AdminAccountView updateAdminAccount(
            UUID actorAdminId,
            UUID targetAdminId,
            String displayName,
            String roleRaw,
            String statusRaw) {
        AdminRole role = (roleRaw == null || roleRaw.isBlank()) ? null : parseAdminRole(roleRaw);
        AccountStatus status = (statusRaw == null || statusRaw.isBlank()) ? null : parseAccountStatus(statusRaw);
        if (actorAdminId.equals(targetAdminId)) {
            if (status == AccountStatus.SUSPENDED) {
                throw new ApiException(ErrorCode.VALIDATION_ERROR, "cannot suspend your own admin account");
            }
            if (role != null && role != AdminRole.SUPER_ADMIN) {
                throw new ApiException(ErrorCode.VALIDATION_ERROR, "cannot demote your own super admin role");
            }
        }
        AdminAccount updated = admins.updateAdmin(targetAdminId, displayName, role, status)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "admin account not found"));
        if (status == AccountStatus.SUSPENDED && adminSessions != null) {
            adminSessions.revokeAllForAdmin(targetAdminId, clock.instant());
        }
        return AuthService.AdminAccountView.from(updated);
    }

    void bootstrapAdminIfEmpty(String email, String password) {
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

    private AuthService.AdminLoginResult issueAdminSession(
            AdminAccount admin,
            String deviceName,
            String ipAddress,
            String userAgent) {
        UUID sessionId = null;
        if (adminSessions != null) {
            Instant expiresAt = clock.instant().plus(Duration.ofHours(24));
            AdminSession created = adminSessions.create(
                    admin.id(),
                    (deviceName == null || deviceName.isBlank()) ? "管理后台浏览器" : deviceName.trim(),
                    ipAddress == null ? "" : ipAddress.trim(),
                    userAgent == null ? "" : userAgent.trim(),
                    expiresAt);
            sessionId = created.id();
        }
        String token = jwtService.issueAccessToken(
                new AuthPrincipal(admin.id(), sessionId, admin.email(), true, admin.role().wireValue()));
        return new AuthService.AdminLoginResult(token, false, null, AuthService.AdminAccountView.from(admin));
    }

    private AdminTotpManager totpManager() {
        return new AdminTotpManager(admins, passwordHasher, jwtService, cipher, clock);
    }

    private static AdminRole parseAdminRole(String raw) {
        if (raw == null || raw.isBlank()) {
            return AdminRole.ADMIN;
        }
        try {
            return AdminRole.fromWire(raw.trim().toLowerCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "role must be super_admin, admin, or auditor");
        }
    }

    private static AccountStatus parseAccountStatus(String raw) {
        try {
            return AccountStatus.fromWire(raw.trim().toLowerCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "status must be active or suspended");
        }
    }

    private static String normalizeEmail(String email) {
        if (email == null || !email.contains("@")) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "valid email address is required");
        }
        return email.trim().toLowerCase(Locale.ROOT);
    }
}
