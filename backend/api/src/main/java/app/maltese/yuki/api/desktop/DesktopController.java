package app.maltese.yuki.api.desktop;

import app.maltese.yuki.api.auth.AuthPrincipal;
import app.maltese.yuki.api.auth.AuthService;
import app.maltese.yuki.api.error.ApiException;
import app.maltese.yuki.api.error.ErrorCode;
import app.maltese.yuki.domain.desktop.DesktopProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.UUID;

/**
 * Reserved Phase 8 per-assistant cloud desktop control-plane endpoints.
 * Returns {@code 501 desktop_disabled} while {@code yuki.desktop.enabled=false}.
 */
@RestController
@RequestMapping("/api/v1/assistants/{assistantId}/desktop")
public final class DesktopController {

    private final AuthService authService;
    private final DesktopProvider desktopProvider;

    public DesktopController(AuthService authService, DesktopProvider desktopProvider) {
        this.authService = authService;
        this.desktopProvider = desktopProvider;
    }

    @GetMapping
    public Map<String, Object> getDesktop(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable UUID assistantId) {
        authService.authenticateBearer(authHeader);
        requireEnabled();
        return Map.of("assistantId", assistantId.toString(), "status", "cold");
    }

    @PostMapping("/start")
    public Map<String, Object> startDesktop(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable UUID assistantId) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        requireEnabled();
        DesktopProvider.ViewerTicket viewer = desktopProvider.issueViewerTicket(principal.subjectId(), assistantId);
        return Map.of("status", "running", "viewer", viewer);
    }

    @PostMapping("/pause")
    public Map<String, Object> pauseDesktop(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable UUID assistantId) {
        authService.authenticateBearer(authHeader);
        requireEnabled();
        return Map.of("assistantId", assistantId.toString(), "status", "paused");
    }

    private void requireEnabled() {
        if (!desktopProvider.isEnabled()) {
            throw new ApiException(ErrorCode.DESKTOP_DISABLED, "Cloud desktop is currently disabled");
        }
    }
}
