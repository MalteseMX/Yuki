package app.maltese.yuki.api.auth;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
public final class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    public record RegisterRequest(
            @NotBlank @Email String email,
            String username,
            String displayName,
            @NotBlank @Size(min = 8, max = 128) String password,
            String timezone,
            String deviceId,
            String deviceName,
            String platform,
            String turnstileToken,
            String emailVerificationCode
    ) {
        public RegisterRequest(
                String email,
                String username,
                String displayName,
                String password,
                String timezone,
                String deviceId,
                String deviceName,
                String platform) {
            this(email, username, displayName, password, timezone, deviceId, deviceName, platform, null, null);
        }

        public RegisterRequest(
                String email,
                String username,
                String displayName,
                String password,
                String timezone,
                String deviceId,
                String deviceName,
                String platform,
                String turnstileToken) {
            this(email, username, displayName, password, timezone, deviceId, deviceName, platform, turnstileToken, null);
        }
    }

    public record SendRegisterEmailCodeRequest(
            @NotBlank @Email String email,
            String turnstileToken
    ) {
    }

    public record ForgotPasswordRequest(
            @NotBlank @Email String email,
            String turnstileToken
    ) {
    }

    public record ResetPasswordRequest(
            @NotBlank @Email String email,
            @NotBlank String code,
            @NotBlank @Size(min = 8, max = 128) String newPassword
    ) {
    }

    public record LoginRequest(
            String identifier,
            String email,
            @NotBlank String password,
            String deviceId,
            String deviceName,
            String platform
    ) {
        String effectiveIdentifier() {
            return (identifier != null && !identifier.isBlank()) ? identifier : email;
        }
    }

    public record RefreshRequest(
            @NotBlank String refreshToken,
            String deviceId,
            String deviceName,
            String platform
    ) {
    }

    public record UpdateMeRequest(
            String displayName,
            UUID avatarAssetId,
            JsonNode settings
    ) {
    }

    public record ChangePasswordRequest(
            String currentPassword,
            @NotBlank @Size(min = 8, max = 128) String newPassword
    ) {
    }

    public record DeleteAccountRequest(
            String password,
            String totpCode,
            @NotBlank String confirmation
    ) {
    }

    public record PushTokenRequest(
            @NotBlank String pushToken,
            String platform
    ) {
    }

    public record InterestTopic(String id, String label, String subtitle, String icon) {
    }

    private static final List<InterestTopic> DEFAULT_INTERESTS = List.of(
            new InterestTopic("engineering", "Software Engineering", "Architecture, debugging, and code reviews", "code"),
            new InterestTopic("research", "Research & Reading", "Papers, summaries, and knowledge notes", "book"),
            new InterestTopic("planning", "Daily Planning", "Schedules, reminders, and weekly goals", "calendar"),
            new InterestTopic("writing", "Writing & Editing", "Drafts, emails, and polished documents", "pen"),
            new InterestTopic("finance", "Personal Finance", "Budgets, tracking, and market briefs", "chart"));

    @GetMapping("/auth/config")
    @RequireAuth(AccessLevel.PUBLIC)
    public AuthSecuritySettingsService.PublicAuthConfigView authConfig() {
        return authService.getPublicAuthConfig();
    }

    @PostMapping("/auth/register/email-code")
    @RequireAuth(AccessLevel.PUBLIC)
    public EmailVerificationService.SendEmailCodeResult sendRegisterEmailCode(
            @Valid @RequestBody SendRegisterEmailCodeRequest body,
            HttpServletRequest request) {
        String ip = request == null ? "" : request.getRemoteAddr();
        return authService.sendRegistrationEmailCode(body.email(), ip, body.turnstileToken());
    }

    @PostMapping("/auth/password/forgot")
    @RequireAuth(AccessLevel.PUBLIC)
    public EmailVerificationService.SendEmailCodeResult forgotPassword(
            @Valid @RequestBody ForgotPasswordRequest body,
            HttpServletRequest request) {
        String ip = request == null ? "" : request.getRemoteAddr();
        return authService.requestPasswordReset(body.email(), ip, body.turnstileToken());
    }

    @PostMapping("/auth/password/reset")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @RequireAuth(AccessLevel.PUBLIC)
    public void resetPassword(@Valid @RequestBody ResetPasswordRequest body) {
        authService.resetPassword(body.email(), body.code(), body.newPassword());
    }

    @PostMapping("/auth/register")
    @RequireAuth(AccessLevel.PUBLIC)
    public AuthService.AuthTokensView register(
            @Valid @RequestBody RegisterRequest body,
            HttpServletRequest request) {
        String ip = request == null ? "" : request.getRemoteAddr();
        return authService.register(
                body.email(),
                body.username(),
                body.password(),
                body.displayName(),
                body.timezone(),
                body.deviceId(),
                body.deviceName(),
                body.platform(),
                ip,
                body.turnstileToken(),
                body.emailVerificationCode());
    }

    @PostMapping("/auth/login")
    @RequireAuth(AccessLevel.PUBLIC)
    public AuthService.AuthTokensView login(
            @Valid @RequestBody LoginRequest body,
            HttpServletRequest request) {
        String ip = request == null ? "" : request.getRemoteAddr();
        return authService.login(
                body.effectiveIdentifier(),
                body.password(),
                body.deviceId(),
                body.deviceName(),
                body.platform(),
                ip);
    }

    @PostMapping("/auth/refresh")
    @RequireAuth(AccessLevel.PUBLIC)
    public AuthService.AuthTokensView refresh(
            @Valid @RequestBody RefreshRequest body,
            HttpServletRequest request) {
        String ip = request == null ? "" : request.getRemoteAddr();
        return authService.refresh(body.refreshToken(), body.deviceId(), body.deviceName(), body.platform(), ip);
    }

    @PostMapping("/auth/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @RequireAuth(AccessLevel.USER)
    public void logout(AuthPrincipal principal) {
        authService.logout(principal);
    }

    @GetMapping("/auth/local-key")
    @RequireAuth(AccessLevel.USER)
    public Map<String, String> localKey(AuthPrincipal principal) {
        return Map.of("localDbKey", authService.getLocalDbKey(principal.subjectId()));
    }

    @PostMapping("/auth/ws-ticket")
    @RequireAuth(AccessLevel.USER)
    public AuthService.WsTicketView wsTicket(AuthPrincipal principal) {
        return authService.issueWsTicket(principal.subjectId());
    }

    @GetMapping("/auth/oauth/providers")
    @RequireAuth(AccessLevel.PUBLIC)
    public Map<String, List<String>> oauthProviders() {
        return Map.of("providers", List.of());
    }

    public record AdminMfaRequest(
            @NotBlank String mfaToken,
            @NotBlank String code
    ) {
    }

    @PostMapping("/admin/auth/login")
    @RequireAuth(AccessLevel.PUBLIC)
    public AuthService.AdminLoginResult adminLogin(
            @Valid @RequestBody LoginRequest body,
            HttpServletRequest request) {
        String ua = request == null ? "" : request.getHeader("User-Agent");
        String ip = request == null ? "" : request.getRemoteAddr();
        return authService.loginAdminWithSession(
                body.effectiveIdentifier(),
                body.password(),
                body.deviceName(),
                ip,
                ua);
    }

    @PostMapping("/admin/auth/mfa")
    @RequireAuth(AccessLevel.PUBLIC)
    public AuthService.AdminLoginResult adminVerifyMfa(
            @Valid @RequestBody AdminMfaRequest body,
            HttpServletRequest request) {
        String ua = request == null ? "" : request.getHeader("User-Agent");
        String ip = request == null ? "" : request.getRemoteAddr();
        return authService.verifyAdminMfa(body.mfaToken(), body.code(), "管理后台浏览器", ip, ua);
    }

    @GetMapping("/me")
    @RequireAuth(AccessLevel.USER)
    public AuthService.UserView me(AuthPrincipal principal) {
        return authService.getUserView(principal.subjectId());
    }

    @PatchMapping("/me")
    @RequireAuth(AccessLevel.USER)
    public AuthService.UserView updateMe(AuthPrincipal principal, @RequestBody UpdateMeRequest body) {
        return authService.updateMe(principal.subjectId(), body.displayName(), body.avatarAssetId(), body.settings());
    }

    @DeleteMapping("/me")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @RequireAuth(AccessLevel.USER)
    public void deleteMe(AuthPrincipal principal, @Valid @RequestBody DeleteAccountRequest body) {
        authService.deleteAccount(principal.subjectId(), body.password(), body.confirmation());
    }

    @PostMapping("/me/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @RequireAuth(AccessLevel.USER)
    public void changePassword(AuthPrincipal principal, @Valid @RequestBody ChangePasswordRequest body) {
        authService.changePassword(principal.subjectId(), body.currentPassword(), body.newPassword());
    }

    @GetMapping("/me/sessions")
    @RequireAuth(AccessLevel.USER)
    public Map<String, List<AuthService.UserSessionView>> listSessions(AuthPrincipal principal) {
        return Map.of("items", authService.listSessions(principal.subjectId(), principal.sessionId()));
    }

    @DeleteMapping("/me/sessions/{sessionId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @RequireAuth(AccessLevel.USER)
    public void revokeSession(AuthPrincipal principal, @PathVariable UUID sessionId) {
        authService.revokeSession(principal.subjectId(), sessionId);
    }

    @PostMapping("/me/sessions/revoke-others")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @RequireAuth(AccessLevel.USER)
    public void revokeOtherSessions(AuthPrincipal principal) {
        authService.revokeOtherSessions(principal.subjectId(), principal.sessionId());
    }

    @PutMapping("/devices/{deviceId}/push-token")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @RequireAuth(AccessLevel.USER)
    public void upsertPushToken(
            AuthPrincipal principal,
            @PathVariable String deviceId,
            @Valid @RequestBody PushTokenRequest body) {
        authService.upsertPushToken(principal.subjectId(), deviceId, body.platform(), body.pushToken());
    }

    @GetMapping("/interests")
    @RequireAuth(AccessLevel.PUBLIC)
    public Map<String, List<InterestTopic>> listInterests() {
        return Map.of("items", DEFAULT_INTERESTS);
    }
}
