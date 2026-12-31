package app.maltese.yuki.api.auth;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Admin endpoints for live registration anti-abuse &amp; Cloudflare Turnstile configuration.
 */
@RestController
@RequestMapping("/api/v1/admin/settings/auth-security")
@RequireAuth(AccessLevel.ADMIN_READ)
public final class AdminAuthSecurityController {

    private final AuthSecuritySettingsService settingsService;

    public AdminAuthSecurityController(AuthSecuritySettingsService settingsService) {
        this.settingsService = settingsService;
    }

    @GetMapping
    public AuthSecuritySettingsService.AdminAuthSecurityView getAuthSecurity() {
        return settingsService.getAdminView();
    }

    @PatchMapping
    @RequireAuth(AccessLevel.ADMIN_WRITE)
    public AuthSecuritySettingsService.AdminAuthSecurityView updateAuthSecurity(
            AuthPrincipal admin,
            @RequestBody AuthSecuritySettingsService.UpdateAuthSecurityRequest body) {
        return settingsService.update(admin.subjectId(), body);
    }
}
