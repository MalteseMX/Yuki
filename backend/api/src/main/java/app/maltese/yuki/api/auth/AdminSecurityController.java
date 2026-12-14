package app.maltese.yuki.api.auth;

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
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin")
public final class AdminSecurityController {

    private final AuthService authService;

    public AdminSecurityController(AuthService authService) {
        this.authService = authService;
    }

    public record ChangeAdminPasswordRequest(
            @NotBlank String currentPassword,
            @NotBlank @Size(min = 8, max = 128) String newPassword
    ) {
    }

    public record VerifyTotpCodeRequest(@NotBlank String code) {
    }

    public record DisableTotpRequest(
            @NotBlank String password,
            @NotBlank String code
    ) {
    }

    public record CreateAdminRequest(
            @NotBlank @Email String email,
            @NotBlank @Size(min = 8, max = 128) String password,
            String displayName,
            String role
    ) {
    }

    public record UpdateAdminRequest(
            String displayName,
            String role,
            String status
    ) {
    }

    @GetMapping("/me")
    public Map<String, AuthService.AdminAccountView> me(
            @RequestHeader(value = "Authorization", required = false) String authHeader) {
        AuthPrincipal admin = authService.requireAdmin(authHeader);
        return Map.of("admin", authService.getAdminProfile(admin.subjectId()));
    }

    @PostMapping("/me/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void changePassword(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @Valid @RequestBody ChangeAdminPasswordRequest body) {
        AuthPrincipal admin = authService.requireAdmin(authHeader);
        authService.changeAdminPassword(
                admin.subjectId(), admin.sessionId(), body.currentPassword(), body.newPassword());
    }

    @PostMapping("/me/totp/setup")
    public AuthService.TotpSetupView setupTotp(
            @RequestHeader(value = "Authorization", required = false) String authHeader) {
        AuthPrincipal admin = authService.requireAdmin(authHeader);
        return authService.setupAdminTotp(admin.subjectId());
    }

    @PostMapping("/me/totp/enable")
    public Map<String, List<String>> enableTotp(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @Valid @RequestBody VerifyTotpCodeRequest body) {
        AuthPrincipal admin = authService.requireAdmin(authHeader);
        return Map.of("recoveryCodes", authService.enableAdminTotp(admin.subjectId(), body.code()));
    }

    @PostMapping("/me/totp/disable")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void disableTotp(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @Valid @RequestBody DisableTotpRequest body) {
        AuthPrincipal admin = authService.requireAdmin(authHeader);
        authService.disableAdminTotp(admin.subjectId(), body.password(), body.code());
    }

    @GetMapping("/me/sessions")
    public Map<String, List<AuthService.AdminSessionView>> listMySessions(
            @RequestHeader(value = "Authorization", required = false) String authHeader) {
        AuthPrincipal admin = authService.requireAdmin(authHeader);
        return Map.of("items", authService.listAdminSessions(admin.subjectId(), admin.sessionId()));
    }

    @DeleteMapping("/me/sessions/{sessionId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revokeMySession(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable UUID sessionId) {
        AuthPrincipal admin = authService.requireAdmin(authHeader);
        authService.revokeAdminSession(admin.subjectId(), sessionId);
    }

    @GetMapping("/admins")
    public Map<String, List<AuthService.AdminAccountView>> listAdmins(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestParam(value = "q", required = false) String q,
            @RequestParam(value = "limit", defaultValue = "50") int limit,
            @RequestParam(value = "offset", defaultValue = "0") int offset) {
        authService.requireAdmin(authHeader);
        return Map.of("items", authService.listAdmins(q, limit, offset));
    }

    @PostMapping("/admins")
    @ResponseStatus(HttpStatus.CREATED)
    public AuthService.AdminAccountView createAdmin(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @Valid @RequestBody CreateAdminRequest body) {
        authService.requireSuperAdmin(authHeader);
        return authService.createAdminAccount(body.email(), body.password(), body.displayName(), body.role());
    }

    @PatchMapping("/admins/{adminId}")
    public AuthService.AdminAccountView updateAdmin(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable UUID adminId,
            @RequestBody UpdateAdminRequest body) {
        AuthPrincipal actor = authService.requireSuperAdmin(authHeader);
        return authService.updateAdminAccount(
                actor.subjectId(),
                adminId,
                body == null ? null : body.displayName(),
                body == null ? null : body.role(),
                body == null ? null : body.status());
    }
}
