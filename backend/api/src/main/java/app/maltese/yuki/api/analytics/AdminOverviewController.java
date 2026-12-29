package app.maltese.yuki.api.analytics;

import app.maltese.yuki.api.auth.AccessLevel;
import app.maltese.yuki.api.auth.RequireAuth;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin")
@RequireAuth(AccessLevel.ADMIN_READ)
public final class AdminOverviewController {

    private final AdminOverviewService overviewService;

    public AdminOverviewController(AdminOverviewService overviewService) {
        this.overviewService = overviewService;
    }

    @GetMapping("/overview")
    public AdminOverviewService.AdminOverviewView getOverview(
            @RequestParam(value = "from", required = false) Instant from,
            @RequestParam(value = "to", required = false) Instant to,
            @RequestParam(value = "userId", required = false) UUID userId) {
        return overviewService.getFullOverview(from, to, userId);
    }
}
