package app.maltese.yuki.api.risk;

import app.maltese.yuki.api.auth.AuthPrincipal;
import app.maltese.yuki.api.auth.AuthService;
import app.maltese.yuki.domain.admin.AdminConsoleRepository;
import app.maltese.yuki.domain.telemetry.AuditLogQuery;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin")
public final class AdminRiskPolicyController {

    private final AuthService authService;
    private final RiskPolicyService riskPolicyService;
    private final AdminConsoleRepository adminConsoleRepository;

    public AdminRiskPolicyController(
            AuthService authService,
            RiskPolicyService riskPolicyService,
            ObjectProvider<AdminConsoleRepository> adminConsoleRepositoryProvider) {
        this.authService = authService;
        this.riskPolicyService = riskPolicyService;
        this.adminConsoleRepository = adminConsoleRepositoryProvider == null
                ? null
                : adminConsoleRepositoryProvider.getIfAvailable();
    }

    public record PublishPolicyRequest(JsonNode spec, String note) {
    }

    @GetMapping("/risk/policy")
    public RiskPolicyService.RiskPolicyView getActivePolicy(
            @RequestHeader(value = "Authorization", required = false) String authHeader) {
        authService.requireAdmin(authHeader);
        return riskPolicyService.getActivePolicy();
    }

    @GetMapping("/risk/policy/history")
    public Map<String, List<RiskPolicyService.RiskPolicyView>> listPolicyHistory(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestParam(value = "limit", defaultValue = "20") int limit) {
        authService.requireAdmin(authHeader);
        if (adminConsoleRepository == null) {
            return Map.of("items", List.of(riskPolicyService.getActivePolicy()));
        }
        return Map.of("items", adminConsoleRepository.listRiskPolicyHistory(limit).stream()
                .map(riskPolicyService::toView)
                .toList());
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
            @RequestParam(value = "action", required = false) String action,
            @RequestParam(value = "severity", required = false) String severity,
            @RequestParam(value = "outcome", required = false) String outcome,
            @RequestParam(value = "q", required = false) String keyword,
            @RequestParam(value = "from", required = false) Instant from,
            @RequestParam(value = "to", required = false) Instant to,
            @RequestParam(value = "limit", defaultValue = "50") int limit,
            @RequestParam(value = "offset", defaultValue = "0") int offset) {
        authService.requireAdmin(authHeader);
        AuditLogQuery query = new AuditLogQuery(
                userId, category, action, severity, outcome, keyword, from, to, limit, offset);
        return Map.of("items", riskPolicyService.searchAuditLogs(query));
    }
}
