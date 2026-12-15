package app.maltese.yuki.api.desktop;

import app.maltese.yuki.api.auth.AuthPrincipal;
import app.maltese.yuki.api.auth.AuthService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * Phase 8 per-assistant cloud desktop control-plane endpoints.
 * Returns {@code 501 desktop_disabled} while {@code yuki.desktop.enabled=false}.
 */
@RestController
@RequestMapping("/api/v1/assistants/{assistantId}/desktop")
public final class DesktopController {

    private final AuthService authService;
    private final DesktopControlService desktopControlService;

    public DesktopController(AuthService authService, DesktopControlService desktopControlService) {
        this.authService = authService;
        this.desktopControlService = desktopControlService;
    }

    @GetMapping
    public DesktopControlService.DesktopSandboxView getDesktop(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable UUID assistantId) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        return desktopControlService.getDesktop(principal.subjectId(), assistantId);
    }

    @PostMapping("/start")
    public DesktopControlService.DesktopStartResultView startDesktop(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable UUID assistantId) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        return desktopControlService.startDesktop(principal.subjectId(), assistantId);
    }

    @PostMapping("/pause")
    public DesktopControlService.DesktopSandboxView pauseDesktop(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable UUID assistantId) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        return desktopControlService.pauseDesktop(principal.subjectId(), assistantId);
    }

    @DeleteMapping
    public DesktopControlService.DesktopSandboxView destroyDesktop(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable UUID assistantId) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        return desktopControlService.destroyDesktop(principal.subjectId(), assistantId);
    }
}
