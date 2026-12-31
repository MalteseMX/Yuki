package app.maltese.yuki.api.auth;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Admin endpoints for live registration anti-abuse, Cloudflare Turnstile, and SMTP email verification settings.
 */
@RestController
@RequestMapping("/api/v1/admin/settings")
@RequireAuth(AccessLevel.ADMIN_READ)
public final class AdminAuthSecurityController {

    public record SmtpTestRequest(
            @NotBlank @Email String toEmail
    ) {
    }

    private final AuthSecuritySettingsService settingsService;
    private final SmtpSettingsService smtpSettingsService;

    public AdminAuthSecurityController(
            AuthSecuritySettingsService settingsService,
            SmtpSettingsService smtpSettingsService) {
        this.settingsService = settingsService;
        this.smtpSettingsService = smtpSettingsService;
    }

    @GetMapping("/auth-security")
    public AuthSecuritySettingsService.AdminAuthSecurityView getAuthSecurity() {
        return settingsService.getAdminView();
    }

    @PatchMapping("/auth-security")
    @RequireAuth(AccessLevel.ADMIN_WRITE)
    public AuthSecuritySettingsService.AdminAuthSecurityView updateAuthSecurity(
            AuthPrincipal admin,
            @RequestBody AuthSecuritySettingsService.UpdateAuthSecurityRequest body) {
        return settingsService.update(admin.subjectId(), body);
    }

    @GetMapping("/smtp")
    public SmtpSettingsService.AdminSmtpSettingsView getSmtpSettings() {
        return smtpSettingsService.getAdminView();
    }

    @PatchMapping("/smtp")
    @RequireAuth(AccessLevel.ADMIN_WRITE)
    public SmtpSettingsService.AdminSmtpSettingsView updateSmtpSettings(
            AuthPrincipal admin,
            @RequestBody SmtpSettingsService.UpdateSmtpSettingsRequest body) {
        return smtpSettingsService.update(admin.subjectId(), body);
    }

    @PostMapping("/smtp/test")
    @RequireAuth(AccessLevel.ADMIN_WRITE)
    public SmtpSettingsService.SmtpTestResult testSmtpSettings(
            AuthPrincipal admin,
            @Valid @RequestBody SmtpTestRequest body) {
        return smtpSettingsService.sendTestEmail(admin.subjectId(), body.toEmail());
    }
}
