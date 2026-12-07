package app.maltese.yuki.api.desktop;

import app.maltese.yuki.api.auth.AuthPrincipal;
import app.maltese.yuki.api.auth.AuthService;
import app.maltese.yuki.api.error.ApiException;
import app.maltese.yuki.api.error.ErrorCode;
import app.maltese.yuki.api.response.ApiResponse;
import app.maltese.yuki.api.web.RequestId;
import app.maltese.yuki.domain.desktop.DesktopProvider;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Reserved Phase 8 cloud desktop control-plane endpoints.
 * Returns {@code 501 DESKTOP_DISABLED} while {@code yuki.desktop.enabled=false}.
 */
@RestController
@RequestMapping("/api/v1/desktop")
public final class DesktopController {

    private final AuthService authService;
    private final DesktopProvider desktopProvider;

    public DesktopController(AuthService authService, DesktopProvider desktopProvider) {
        this.authService = authService;
        this.desktopProvider = desktopProvider;
    }

    @GetMapping("/status")
    public ApiResponse<Map<String, Object>> status(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            HttpServletRequest request) {
        authService.authenticateBearer(authHeader);
        requireEnabled();
        return ApiResponse.ok(RequestId.from(request), Map.of("status", "cold"));
    }

    @PostMapping("/start")
    public ApiResponse<Map<String, Object>> start(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            HttpServletRequest request) {
        authService.authenticateBearer(authHeader);
        requireEnabled();
        return ApiResponse.ok(RequestId.from(request), Map.of("status", "running"));
    }

    @PostMapping("/pause")
    public ApiResponse<Map<String, Object>> pause(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            HttpServletRequest request) {
        authService.authenticateBearer(authHeader);
        requireEnabled();
        return ApiResponse.ok(RequestId.from(request), Map.of("status", "paused"));
    }

    @PostMapping("/viewer-ticket")
    public ApiResponse<DesktopProvider.ViewerTicket> viewerTicket(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            HttpServletRequest request) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        requireEnabled();
        return ApiResponse.ok(RequestId.from(request), desktopProvider.issueViewerTicket(principal.subjectId()));
    }

    private void requireEnabled() {
        if (!desktopProvider.isEnabled()) {
            throw new ApiException(ErrorCode.DESKTOP_DISABLED, "Cloud desktop is currently disabled");
        }
    }
}
