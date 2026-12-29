package app.maltese.yuki.api.assistant;

import app.maltese.yuki.api.auth.AccessLevel;
import app.maltese.yuki.api.auth.AuthPrincipal;
import app.maltese.yuki.api.auth.RequireAuth;
import app.maltese.yuki.execution.browser.BrowserConfig;
import app.maltese.yuki.execution.mcp.HttpMcpClient;
import app.maltese.yuki.execution.tool.BuiltinToolCatalog;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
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

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
@RequireAuth(AccessLevel.USER)
public final class AssistantController {

    private final AssistantService assistantService;
    private final boolean browserEnabled;
    private final boolean ptcEnabled;
    private final HttpMcpClient mcpClient;

    public AssistantController(
            AssistantService assistantService,
            ObjectProvider<BrowserConfig> browserConfigProvider,
            @Value("${yuki.ptc.enabled:false}") boolean ptcEnabled,
            ObjectProvider<HttpMcpClient> mcpClientProvider) {
        this.assistantService = assistantService;
        BrowserConfig browserConfig = browserConfigProvider == null ? null : browserConfigProvider.getIfAvailable();
        this.browserEnabled = browserConfig != null && browserConfig.enabled();
        this.ptcEnabled = ptcEnabled;
        this.mcpClient = mcpClientProvider == null ? null : mcpClientProvider.getIfAvailable();
    }

    public record CreateAssistantRequest(
            UUID templateId,
            String name,
            String bio,
            String systemPrompt,
            String modelName,
            JsonNode modelConfig,
            JsonNode toolConfig,
            Boolean pinned
    ) {
    }

    public record UpdateAssistantRequest(
            String name,
            String bio,
            String systemPrompt,
            UUID avatarAssetId,
            String modelName,
            JsonNode modelConfig,
            JsonNode toolConfig,
            Boolean pinned,
            Boolean archived
    ) {
    }

    public record SendMessageRequest(
            String clientMsgId,
            String contentText,
            JsonNode parts,
            Long replyToSeq
    ) {
    }

    public record MarkReadRequest(@Min(0) long lastReadSeq) {
    }

    public record DecideApprovalRequest(
            @NotBlank String decision,
            String comment,
            String note
    ) {
        String effectiveNote() {
            return (note != null && !note.isBlank()) ? note : comment;
        }
    }

    public record ToolSpecView(String name, String description, String risk, String source) {
    }

    @GetMapping("/sync/bootstrap")
    public AssistantService.BootstrapView bootstrap(AuthPrincipal principal) {
        return assistantService.syncBootstrap(principal.subjectId());
    }

    @GetMapping("/sync/delta")
    public Map<String, List<AssistantService.AssistantDeltaView>> delta(
            AuthPrincipal principal,
            @RequestParam(value = "cursors", required = false) String cursors,
            @RequestParam(value = "limit", defaultValue = "100") int limit) {
        return Map.of("deltas", assistantService.syncDelta(principal.subjectId(), cursors, limit));
    }

    @GetMapping("/assistant-templates")
    public Map<String, List<AssistantService.AssistantTemplateView>> listTemplates() {
        return Map.of("items", assistantService.listTemplates());
    }

    @GetMapping("/assistants")
    public Map<String, List<AssistantService.AssistantView>> listAssistants(
            AuthPrincipal principal,
            @RequestParam(value = "includeArchived", defaultValue = "false") boolean includeArchived) {
        return Map.of("items", assistantService.listAssistants(principal.subjectId(), includeArchived));
    }

    @GetMapping("/assistants/{assistantId}")
    public AssistantService.AssistantView getAssistant(
            AuthPrincipal principal,
            @PathVariable UUID assistantId) {
        return assistantService.getAssistant(principal.subjectId(), assistantId);
    }

    @PostMapping("/assistants")
    @ResponseStatus(HttpStatus.CREATED)
    public AssistantService.AssistantView createAssistant(
            AuthPrincipal principal,
            @RequestBody CreateAssistantRequest body) {
        return assistantService.createAssistant(
                principal.subjectId(),
                body.templateId(),
                body.name(),
                body.bio(),
                body.systemPrompt(),
                body.modelName(),
                body.modelConfig(),
                body.toolConfig(),
                body.pinned());
    }

    @PatchMapping("/assistants/{assistantId}")
    public AssistantService.AssistantView updateAssistant(
            AuthPrincipal principal,
            @PathVariable UUID assistantId,
            @RequestBody UpdateAssistantRequest body) {
        return assistantService.updateAssistant(
                principal.subjectId(),
                assistantId,
                body.name(),
                body.bio(),
                body.systemPrompt(),
                body.avatarAssetId(),
                body.modelName(),
                body.modelConfig(),
                body.toolConfig(),
                body.pinned(),
                body.archived());
    }

    @DeleteMapping("/assistants/{assistantId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteAssistant(AuthPrincipal principal, @PathVariable UUID assistantId) {
        assistantService.deleteAssistant(principal.subjectId(), assistantId);
    }

    @GetMapping("/assistants/{assistantId}/messages")
    public Map<String, List<AssistantService.MessageView>> listMessages(
            AuthPrincipal principal,
            @PathVariable UUID assistantId,
            @RequestParam(value = "beforeSeq", required = false) Long beforeSeq,
            @RequestParam(value = "afterSeq", required = false) Long afterSeq,
            @RequestParam(value = "limit", defaultValue = "50") int limit) {
        return Map.of("items", assistantService.listMessages(
                principal.subjectId(), assistantId, beforeSeq, afterSeq, limit));
    }

    @PostMapping("/assistants/{assistantId}/messages")
    public AssistantService.MessageView sendMessage(
            AuthPrincipal principal,
            @PathVariable UUID assistantId,
            @RequestBody SendMessageRequest body) {
        return assistantService.sendMessage(
                principal.subjectId(),
                assistantId,
                body.clientMsgId(),
                body.contentText(),
                body.parts(),
                body.replyToSeq());
    }

    @PostMapping("/assistants/{assistantId}/read")
    public AssistantService.MarkReadView markRead(
            AuthPrincipal principal,
            @PathVariable UUID assistantId,
            @Valid @RequestBody MarkReadRequest body) {
        return assistantService.markRead(principal.subjectId(), assistantId, body.lastReadSeq());
    }

    @PostMapping("/runs/{runId}/cancel")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cancelRun(AuthPrincipal principal, @PathVariable UUID runId) {
        assistantService.cancelRun(principal.subjectId(), runId);
    }

    @GetMapping("/assistants/{assistantId}/approvals")
    public Map<String, List<AssistantService.ToolApprovalView>> listApprovals(
            AuthPrincipal principal,
            @PathVariable UUID assistantId,
            @RequestParam(value = "status", required = false) String status) {
        return Map.of("items", assistantService.listApprovals(principal.subjectId(), assistantId, status));
    }

    @PostMapping("/approvals/{approvalId}/decide")
    public AssistantService.ToolApprovalView decideApproval(
            AuthPrincipal principal,
            @PathVariable UUID approvalId,
            @Valid @RequestBody DecideApprovalRequest body) {
        return assistantService.decideApproval(
                principal.subjectId(), approvalId, body.decision(), body.effectiveNote());
    }

    @GetMapping("/tools")
    public Map<String, List<ToolSpecView>> listTools(AuthPrincipal principal) {
        List<ToolSpecView> items = new ArrayList<>();
        BuiltinToolCatalog.listSpecs(browserEnabled, ptcEnabled).stream()
                .map(s -> new ToolSpecView(s.name(), s.description(), s.risk().wireValue(), "builtin"))
                .forEach(items::add);
        if (mcpClient != null) {
            mcpClient.listUserToolSpecs(principal.subjectId()).stream()
                    .map(s -> new ToolSpecView(s.name(), s.description(), s.risk().wireValue(), "mcp"))
                    .forEach(items::add);
        }
        return Map.of("items", items);
    }
}
