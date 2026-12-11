package app.maltese.yuki.api.risk;

import app.maltese.yuki.api.auth.AuthPrincipal;
import app.maltese.yuki.api.auth.AuthService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin")
public final class AdminRiskPolicyController {

    private final AuthService authService;
    private final RiskPolicyService riskPolicyService;

    public AdminRiskPolicyController(AuthService authService, RiskPolicyService riskPolicyService) {
        this.authService = authService;
        this.riskPolicyService = riskPolicyService;
    }

    public record PublishPolicyRequest(JsonNode spec, String note) {
    }

    @GetMapping("/risk/policy")
    public RiskPolicyService.RiskPolicyView getActivePolicy(
            @RequestHeader(value = "Authorization", required = false) String authHeader) {
        authService.requireAdmin(authHeader);
        return riskPolicyService.getActivePolicy();
    }

    @PutMapping("/risk/policy")
    public RiskPolicyService.RiskPolicyView publishPolicy(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestBody PublishPolicyRequest body) {
        AuthPrincipal admin = authService.requireAdmin(authHeader);
        return riskPolicyService.publishPolicy(
                admin.subjectId(), body == null ? null : body.spec(), body == null ? "" : body.note());
    }

    @GetMapping("/audit/logs")
    public Map<String, List<RiskPolicyService.AuditEventView>> listAuditLogs(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestParam(value = "userId", required = false) UUID userId,
            @RequestParam(value = "category", required = false) String category,
            @RequestParam(value = "limit", defaultValue = "50") int limit) {
        authService.requireAdmin(authHeader);
        return Map.of("items", riskPolicyService.listAuditEvents(userId, category, limit));
    }
}
