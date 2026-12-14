package app.maltese.yuki.api.admin;

import app.maltese.yuki.api.auth.AuthPrincipal;
import app.maltese.yuki.api.auth.AuthService;
import app.maltese.yuki.domain.admin.AdminApprovalSummary;
import app.maltese.yuki.domain.admin.AdminCreditAccountSummary;
import app.maltese.yuki.domain.admin.AdminRunSummary;
import app.maltese.yuki.domain.admin.AdminRunTrace;
import app.maltese.yuki.domain.admin.AdminToolCallSummary;
import app.maltese.yuki.domain.admin.AdminUserSummary;
import app.maltese.yuki.domain.admin.AdminWebhookSummary;
import jakarta.validation.constraints.NotBlank;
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
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin")
public final class AdminConsoleController {

    private final AuthService authService;
    private final AdminConsoleService adminService;

    public AdminConsoleController(AuthService authService, AdminConsoleService adminService) {
        this.authService = authService;
        this.adminService = adminService;
    }

    public record UpdateUserRequest(String status, String displayName) {
    }

    public record UpdateCreditStatusRequest(@NotBlank String status, String frozenReason) {
    }

    public record UpsertTemplateRequest(
            String name,
            String avatarUrl,
            String bio,
            String systemPrompt,
            String defaultModelName,
            JsonNode defaultModelConfig,
            JsonNode defaultToolConfig,
            Integer sortOrder,
            Boolean enabled
    ) {
    }

    public record UpdateWebhookAdminRequest(boolean disabledByAdmin) {
    }

    @GetMapping("/users")
    public Map<String, List<AdminUserSummary>> listUsers(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestParam(value = "q", required = false) String q,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "limit", defaultValue = "50") int limit,
            @RequestParam(value = "offset", defaultValue = "0") int offset) {
        authService.requireAdmin(authHeader);
        return Map.of("items", adminService.listUsers(q, status, limit, offset));
    }

    @PatchMapping("/users/{userId}")
    public AdminUserSummary updateUser(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable UUID userId,
            @RequestBody UpdateUserRequest body) {
        AuthPrincipal admin = authService.requireAdmin(authHeader);
        return adminService.updateUser(
                admin.subjectId(), userId,
                body == null ? null : body.status(),
                body == null ? null : body.displayName());
    }

    @GetMapping("/credits/accounts")
    public Map<String, List<AdminCreditAccountSummary>> listCreditAccounts(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestParam(value = "q", required = false) String q,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "limit", defaultValue = "50") int limit,
            @RequestParam(value = "offset", defaultValue = "0") int offset) {
        authService.requireAdmin(authHeader);
        return Map.of("items", adminService.listCreditAccounts(q, status, limit, offset));
    }

    @GetMapping("/credits/accounts/{userId}/ledger")
    public Map<String, List<AdminConsoleService.CreditLedgerView>> listUserCreditLedger(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable UUID userId,
            @RequestParam(value = "beforeId", required = false) Long beforeId,
            @RequestParam(value = "limit", defaultValue = "50") int limit) {
        authService.requireAdmin(authHeader);
        return Map.of("items", adminService.listUserCreditLedger(userId, beforeId, limit));
    }

    @PatchMapping("/credits/accounts/{userId}/status")
    public AdminCreditAccountSummary updateCreditStatus(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable UUID userId,
            @RequestBody UpdateCreditStatusRequest body) {
        AuthPrincipal admin = authService.requireAdmin(authHeader);
        return adminService.updateCreditAccountStatus(
                admin.subjectId(), userId,
                body == null ? null : body.status(),
                body == null ? null : body.frozenReason());
    }

    @GetMapping("/assistant-templates")
    public Map<String, List<AdminConsoleService.TemplateView>> listTemplates(
            @RequestHeader(value = "Authorization", required = false) String authHeader) {
        authService.requireAdmin(authHeader);
        return Map.of("items", adminService.listAllTemplates());
    }

    @PostMapping("/assistant-templates")
    @ResponseStatus(HttpStatus.CREATED)
    public AdminConsoleService.TemplateView createTemplate(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestBody UpsertTemplateRequest body) {
        AuthPrincipal admin = authService.requireAdmin(authHeader);
        return adminService.createTemplate(
                admin.subjectId(),
                body == null ? null : body.name(),
                body == null ? null : body.avatarUrl(),
                body == null ? null : body.bio(),
                body == null ? null : body.systemPrompt(),
                body == null ? null : body.defaultModelName(),
                body == null ? null : body.defaultModelConfig(),
                body == null ? null : body.defaultToolConfig(),
                body == null || body.sortOrder() == null ? 0 : body.sortOrder(),
                body == null || body.enabled() == null || body.enabled());
    }

    @PatchMapping("/assistant-templates/{templateId}")
    public AdminConsoleService.TemplateView updateTemplate(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable UUID templateId,
            @RequestBody UpsertTemplateRequest body) {
        AuthPrincipal admin = authService.requireAdmin(authHeader);
        return adminService.updateTemplate(
                admin.subjectId(),
                templateId,
                body == null ? null : body.name(),
                body == null ? null : body.avatarUrl(),
                body == null ? null : body.bio(),
                body == null ? null : body.systemPrompt(),
                body == null ? null : body.defaultModelName(),
                body == null ? null : body.defaultModelConfig(),
                body == null ? null : body.defaultToolConfig(),
                body == null ? null : body.sortOrder(),
                body == null ? null : body.enabled());
    }

    @DeleteMapping("/assistant-templates/{templateId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteTemplate(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable UUID templateId) {
        AuthPrincipal admin = authService.requireAdmin(authHeader);
        adminService.deleteTemplate(admin.subjectId(), templateId);
    }

    @GetMapping("/runs")
    public Map<String, List<AdminRunSummary>> listRuns(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "minSteps", required = false) Integer minSteps,
            @RequestParam(value = "limit", defaultValue = "50") int limit,
            @RequestParam(value = "offset", defaultValue = "0") int offset) {
        authService.requireAdmin(authHeader);
        return Map.of("items", adminService.listRuns(status, minSteps, limit, offset));
    }

    @GetMapping("/runs/{runId}/trace")
    public AdminRunTrace getRunTrace(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable UUID runId) {
        authService.requireAdmin(authHeader);
        return adminService.getRunTrace(runId);
    }

    @GetMapping("/tool-calls")
    public Map<String, List<AdminToolCallSummary>> listToolCalls(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "reviewDecision", required = false) String reviewDecision,
            @RequestParam(value = "toolName", required = false) String toolName,
            @RequestParam(value = "limit", defaultValue = "50") int limit,
            @RequestParam(value = "offset", defaultValue = "0") int offset) {
        authService.requireAdmin(authHeader);
        return Map.of("items", adminService.listToolCalls(status, reviewDecision, toolName, limit, offset));
    }

    @GetMapping("/approvals")
    public Map<String, List<AdminApprovalSummary>> listApprovals(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "limit", defaultValue = "50") int limit,
            @RequestParam(value = "offset", defaultValue = "0") int offset) {
        authService.requireAdmin(authHeader);
        return Map.of("items", adminService.listApprovals(status, limit, offset));
    }

    @GetMapping("/webhooks")
    public Map<String, List<AdminWebhookSummary>> listWebhooks(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestParam(value = "q", required = false) String q,
            @RequestParam(value = "limit", defaultValue = "50") int limit,
            @RequestParam(value = "offset", defaultValue = "0") int offset) {
        authService.requireAdmin(authHeader);
        return Map.of("items", adminService.listWebhooks(q, limit, offset));
    }

    @PatchMapping("/webhooks/{webhookId}")
    public AdminWebhookSummary updateWebhook(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable UUID webhookId,
            @RequestBody UpdateWebhookAdminRequest body) {
        AuthPrincipal admin = authService.requireAdmin(authHeader);
        return adminService.updateWebhookAdminDisabled(
                admin.subjectId(), webhookId, body != null && body.disabledByAdmin());
    }

    @GetMapping("/settings")
    public Map<String, Object> getSystemSettings(
            @RequestHeader(value = "Authorization", required = false) String authHeader) {
        authService.requireAdmin(authHeader);
        return Map.of("settings", adminService.getSystemSettings().toMap());
    }

    @PatchMapping("/settings")
    public Map<String, Object> updateSystemSettings(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestBody Map<String, Object> body) {
        AuthPrincipal admin = authService.requireAdmin(authHeader);
        return Map.of("settings", adminService.updateSystemSettings(admin.subjectId(), body).toMap());
    }
}
