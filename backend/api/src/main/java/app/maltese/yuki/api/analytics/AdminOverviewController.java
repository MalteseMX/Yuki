package app.maltese.yuki.api.analytics;

import app.maltese.yuki.api.auth.AuthService;
import app.maltese.yuki.domain.telemetry.PlatformOverviewMetrics;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin")
public final class AdminOverviewController {

    private final AuthService authService;
    private final AdminOverviewService overviewService;

    public AdminOverviewController(AuthService authService, AdminOverviewService overviewService) {
        this.authService = authService;
        this.overviewService = overviewService;
    }

    @GetMapping("/overview")
    public PlatformOverviewMetrics getOverview(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestParam(value = "from", required = false) Instant from,
            @RequestParam(value = "to", required = false) Instant to,
            @RequestParam(value = "userId", required = false) UUID userId) {
        authService.requireAdmin(authHeader);
        return overviewService.getOverview(from, to, userId);
    }
}
