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
import org.springframework.web.bind.annotation.RequestHeader;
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
            String platform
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

    @PostMapping("/auth/register")
    public AuthService.AuthTokensView register(@Valid @RequestBody RegisterRequest body) {
        return authService.register(
                body.email(),
                body.username(),
                body.password(),
                body.displayName(),
                body.timezone(),
                body.deviceId(),
                body.deviceName(),
                body.platform());
    }

    @PostMapping("/auth/login")
    public AuthService.AuthTokensView login(@Valid @RequestBody LoginRequest body) {
        return authService.login(
                body.effectiveIdentifier(),
                body.password(),
                body.deviceId(),
                body.deviceName(),
                body.platform());
    }

    @PostMapping("/auth/refresh")
    public AuthService.AuthTokensView refresh(@Valid @RequestBody RefreshRequest body) {
        return authService.refresh(body.refreshToken(), body.deviceId(), body.deviceName(), body.platform());
    }

    @PostMapping("/auth/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(@RequestHeader(value = "Authorization", required = false) String authHeader) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        authService.logout(principal);
    }

    @GetMapping("/auth/local-key")
    public Map<String, String> localKey(@RequestHeader(value = "Authorization", required = false) String authHeader) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        return Map.of("localDbKey", authService.getLocalDbKey(principal.subjectId()));
    }

    @PostMapping("/auth/ws-ticket")
    public AuthService.WsTicketView wsTicket(
            @RequestHeader(value = "Authorization", required = false) String authHeader) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        return authService.issueWsTicket(principal.subjectId());
    }

    @GetMapping("/auth/oauth/providers")
    public Map<String, List<String>> oauthProviders() {
        return Map.of("providers", List.of());
    }

    public record AdminMfaRequest(
            @NotBlank String mfaToken,
            @NotBlank String code
    ) {
    }

    @PostMapping("/admin/auth/login")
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
    public AuthService.AdminLoginResult adminVerifyMfa(
            @Valid @RequestBody AdminMfaRequest body,
            HttpServletRequest request) {
        String ua = request == null ? "" : request.getHeader("User-Agent");
        String ip = request == null ? "" : request.getRemoteAddr();
        return authService.verifyAdminMfa(body.mfaToken(), body.code(), "管理后台浏览器", ip, ua);
    }

    @GetMapping("/me")
    public AuthService.UserView me(@RequestHeader(value = "Authorization", required = false) String authHeader) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        return authService.getUserView(principal.subjectId());
    }

    @PatchMapping("/me")
    public AuthService.UserView updateMe(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestBody UpdateMeRequest body) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        return authService.updateMe(principal.subjectId(), body.displayName(), body.avatarAssetId(), body.settings());
    }

    @DeleteMapping("/me")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteMe(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @Valid @RequestBody DeleteAccountRequest body) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        authService.deleteAccount(principal.subjectId(), body.password(), body.confirmation());
    }

    @PostMapping("/me/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void changePassword(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @Valid @RequestBody ChangePasswordRequest body) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        authService.changePassword(principal.subjectId(), body.currentPassword(), body.newPassword());
    }

    @GetMapping("/me/sessions")
    public Map<String, List<AuthService.UserSessionView>> listSessions(
            @RequestHeader(value = "Authorization", required = false) String authHeader) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        return Map.of("items", authService.listSessions(principal.subjectId(), principal.sessionId()));
    }

    @DeleteMapping("/me/sessions/{sessionId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revokeSession(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable UUID sessionId) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        authService.revokeSession(principal.subjectId(), sessionId);
    }

    @PostMapping("/me/sessions/revoke-others")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revokeOtherSessions(
            @RequestHeader(value = "Authorization", required = false) String authHeader) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        authService.revokeOtherSessions(principal.subjectId(), principal.sessionId());
    }

    @PutMapping("/devices/{deviceId}/push-token")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void upsertPushToken(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable String deviceId,
            @Valid @RequestBody PushTokenRequest body) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        authService.upsertPushToken(principal.subjectId(), deviceId, body.platform(), body.pushToken());
    }

    @GetMapping("/interests")
    public Map<String, List<InterestTopic>> listInterests() {
        return Map.of("items", DEFAULT_INTERESTS);
    }
}
