package app.maltese.yuki.api.admin;

import app.maltese.yuki.api.auth.AccessLevel;
import app.maltese.yuki.api.auth.AuthPrincipal;
import app.maltese.yuki.api.auth.RequireAuth;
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
@RequireAuth(AccessLevel.ADMIN_READ)
public final class AdminConsoleController {

    private final AdminConsoleService adminService;

    public AdminConsoleController(AdminConsoleService adminService) {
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
            @RequestParam(value = "q", required = false) String q,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "limit", defaultValue = "50") int limit,
            @RequestParam(value = "offset", defaultValue = "0") int offset) {
        return Map.of("items", adminService.listUsers(q, status, limit, offset));
    }

    @PatchMapping("/users/{userId}")
    @RequireAuth(AccessLevel.ADMIN_WRITE)
    public AdminUserSummary updateUser(
            AuthPrincipal admin,
            @PathVariable UUID userId,
            @RequestBody UpdateUserRequest body) {
        return adminService.updateUser(
                admin.subjectId(), userId,
                body == null ? null : body.status(),
                body == null ? null : body.displayName());
    }

    @GetMapping("/credits/accounts")
    public Map<String, List<AdminCreditAccountSummary>> listCreditAccounts(
            @RequestParam(value = "q", required = false) String q,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "limit", defaultValue = "50") int limit,
            @RequestParam(value = "offset", defaultValue = "0") int offset) {
        return Map.of("items", adminService.listCreditAccounts(q, status, limit, offset));
    }

    @GetMapping("/credits/accounts/{userId}/ledger")
    public Map<String, List<AdminConsoleService.CreditLedgerView>> listUserCreditLedger(
            @PathVariable UUID userId,
            @RequestParam(value = "beforeId", required = false) Long beforeId,
            @RequestParam(value = "limit", defaultValue = "50") int limit) {
        return Map.of("items", adminService.listUserCreditLedger(userId, beforeId, limit));
    }

    @PatchMapping("/credits/accounts/{userId}/status")
    @RequireAuth(AccessLevel.ADMIN_WRITE)
    public AdminCreditAccountSummary updateCreditStatus(
            AuthPrincipal admin,
            @PathVariable UUID userId,
            @RequestBody UpdateCreditStatusRequest body) {
        return adminService.updateCreditAccountStatus(
                admin.subjectId(), userId,
                body == null ? null : body.status(),
                body == null ? null : body.frozenReason());
    }

    @GetMapping("/assistant-templates")
    public Map<String, List<AdminConsoleService.TemplateView>> listTemplates() {
        return Map.of("items", adminService.listAllTemplates());
    }

    @PostMapping("/assistant-templates")
    @ResponseStatus(HttpStatus.CREATED)
    @RequireAuth(AccessLevel.ADMIN_WRITE)
    public AdminConsoleService.TemplateView createTemplate(
            AuthPrincipal admin,
            @RequestBody UpsertTemplateRequest body) {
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
    @RequireAuth(AccessLevel.ADMIN_WRITE)
    public AdminConsoleService.TemplateView updateTemplate(
            AuthPrincipal admin,
            @PathVariable UUID templateId,
            @RequestBody UpsertTemplateRequest body) {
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
    @RequireAuth(AccessLevel.ADMIN_WRITE)
    public void deleteTemplate(AuthPrincipal admin, @PathVariable UUID templateId) {
        adminService.deleteTemplate(admin.subjectId(), templateId);
    }

    @GetMapping("/runs")
    public Map<String, List<AdminRunSummary>> listRuns(
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "minSteps", required = false) Integer minSteps,
            @RequestParam(value = "limit", defaultValue = "50") int limit,
            @RequestParam(value = "offset", defaultValue = "0") int offset) {
        return Map.of("items", adminService.listRuns(status, minSteps, limit, offset));
    }

    @GetMapping("/runs/{runId}/trace")
    public AdminRunTrace getRunTrace(@PathVariable UUID runId) {
        return adminService.getRunTrace(runId);
    }

    @GetMapping("/tool-calls")
    public Map<String, List<AdminToolCallSummary>> listToolCalls(
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "reviewDecision", required = false) String reviewDecision,
            @RequestParam(value = "toolName", required = false) String toolName,
            @RequestParam(value = "limit", defaultValue = "50") int limit,
            @RequestParam(value = "offset", defaultValue = "0") int offset) {
        return Map.of("items", adminService.listToolCalls(status, reviewDecision, toolName, limit, offset));
    }

    @GetMapping("/approvals")
    public Map<String, List<AdminApprovalSummary>> listApprovals(
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "limit", defaultValue = "50") int limit,
            @RequestParam(value = "offset", defaultValue = "0") int offset) {
        return Map.of("items", adminService.listApprovals(status, limit, offset));
    }

    @GetMapping("/webhooks")
    public Map<String, List<AdminWebhookSummary>> listWebhooks(
            @RequestParam(value = "q", required = false) String q,
            @RequestParam(value = "limit", defaultValue = "50") int limit,
            @RequestParam(value = "offset", defaultValue = "0") int offset) {
        return Map.of("items", adminService.listWebhooks(q, limit, offset));
    }

    @PatchMapping("/webhooks/{webhookId}")
    @RequireAuth(AccessLevel.ADMIN_WRITE)
    public AdminWebhookSummary updateWebhook(
            AuthPrincipal admin,
            @PathVariable UUID webhookId,
            @RequestBody UpdateWebhookAdminRequest body) {
        return adminService.updateWebhookAdminDisabled(
                admin.subjectId(), webhookId, body != null && body.disabledByAdmin());
    }

    @GetMapping("/settings")
    public Map<String, Object> getSystemSettings() {
        return Map.of("settings", adminService.getSystemSettings().toMap());
    }

    @PatchMapping("/settings")
    @RequireAuth(AccessLevel.ADMIN_WRITE)
    public Map<String, Object> updateSystemSettings(
            AuthPrincipal admin,
            @RequestBody Map<String, Object> body) {
        return Map.of("settings", adminService.updateSystemSettings(admin.subjectId(), body).toMap());
    }
}
