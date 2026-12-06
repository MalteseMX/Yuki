package app.maltese.yuki.api.conversation;

import app.maltese.yuki.api.auth.AuthPrincipal;
import app.maltese.yuki.api.auth.AuthService;
import app.maltese.yuki.api.error.ApiException;
import app.maltese.yuki.api.error.ErrorCode;
import app.maltese.yuki.api.response.ApiResponse;
import app.maltese.yuki.api.web.RequestId;
import app.maltese.yuki.common.pagination.PageRequest;
import app.maltese.yuki.domain.agent.AgentRun;
import app.maltese.yuki.domain.conversation.Conversation;
import app.maltese.yuki.domain.conversation.ConversationUpdate;
import app.maltese.yuki.domain.conversation.Message;
import app.maltese.yuki.domain.shared.ReasoningEffort;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/conversations")
public final class ConversationController {

    private final AuthService authService;
    private final ConversationService conversationService;

    public ConversationController(AuthService authService, ConversationService conversationService) {
        this.authService = authService;
        this.conversationService = conversationService;
    }

    public record CreateConversationRequest(
            UUID folderId,
            String title,
            String modelName,
            String reasoningEffort
    ) {
    }

    public record UpdateConversationRequest(
            UUID folderId,
            Boolean clearFolder,
            String title,
            String modelName,
            String reasoningEffort,
            Boolean pinned,
            Boolean archived
    ) {
    }

    public record PostMessageRequest(
            String content,
            List<UUID> mediaAssetIds,
            String modelName,
            String reasoningEffort
    ) {
    }

    @GetMapping
    public ApiResponse<List<Conversation>> listConversations(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestParam(value = "folder_id", required = false) UUID folderId,
            @RequestParam(value = "q", required = false) String query,
            @RequestParam(value = "archived", required = false) Boolean archived,
            @RequestParam(value = "limit", required = false) Integer limit,
            @RequestParam(value = "offset", required = false) Integer offset,
            HttpServletRequest request) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        List<Conversation> items = conversationService.listConversations(
                principal.subjectId(), folderId, query, archived, PageRequest.of(limit, offset));
        return ApiResponse.ok(RequestId.from(request), items);
    }

    @PostMapping
    public ApiResponse<Conversation> createConversation(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestBody(required = false) CreateConversationRequest body,
            HttpServletRequest request) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        CreateConversationRequest safe = body == null ? new CreateConversationRequest(null, null, null, null) : body;
        Conversation created = conversationService.createConversation(
                principal.subjectId(),
                safe.folderId(),
                safe.title(),
                safe.modelName(),
                parseEffort(safe.reasoningEffort()));
        return ApiResponse.ok(RequestId.from(request), created);
    }

    @GetMapping("/{id}")
    public ApiResponse<Conversation> getConversation(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable UUID id,
            HttpServletRequest request) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        return ApiResponse.ok(RequestId.from(request), conversationService.getConversation(principal.subjectId(), id));
    }

    @PatchMapping("/{id}")
    public ApiResponse<Conversation> updateConversation(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable UUID id,
            @RequestBody UpdateConversationRequest body,
            HttpServletRequest request) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        ConversationUpdate patch = new ConversationUpdate(
                body.folderId(),
                Boolean.TRUE.equals(body.clearFolder()),
                body.title(),
                body.modelName(),
                parseEffort(body.reasoningEffort()),
                body.pinned(),
                body.archived());
        return ApiResponse.ok(
                RequestId.from(request),
                conversationService.updateConversation(principal.subjectId(), id, patch));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Map<String, Object>> deleteConversation(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable UUID id,
            HttpServletRequest request) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        conversationService.deleteConversation(principal.subjectId(), id);
        return ApiResponse.ok(RequestId.from(request), Map.of("deleted", true));
    }

    @GetMapping("/{id}/messages")
    public ApiResponse<List<Message>> listMessages(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable UUID id,
            @RequestParam(value = "after_seq", required = false) Long afterSeq,
            @RequestParam(value = "before_seq", required = false) Long beforeSeq,
            @RequestParam(value = "limit", defaultValue = "50") int limit,
            HttpServletRequest request) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        List<Message> messages = conversationService.listMessages(
                principal.subjectId(), id, afterSeq, beforeSeq, limit);
        return ApiResponse.ok(RequestId.from(request), messages);
    }

    @GetMapping("/{id}/context/status")
    public ApiResponse<ConversationService.ContextStatus> getContextStatus(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable UUID id,
            HttpServletRequest request) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        return ApiResponse.ok(
                RequestId.from(request),
                conversationService.getContextStatus(principal.subjectId(), id));
    }

    @PostMapping("/{id}/context/compact")
    public ApiResponse<Map<String, Object>> triggerCompact(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable UUID id,
            HttpServletRequest request) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        conversationService.requestManualCompact(principal.subjectId(), id);
        return ApiResponse.ok(RequestId.from(request), Map.of("accepted", true));
    }

    @PostMapping("/{id}/messages")
    public ApiResponse<ConversationService.PostMessageResult> postMessage(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable UUID id,
            @RequestBody PostMessageRequest body,
            HttpServletRequest request) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        ConversationService.PostMessageResult result = conversationService.postMessage(
                principal.subjectId(),
                id,
                body.content(),
                body.mediaAssetIds(),
                body.modelName(),
                parseEffort(body.reasoningEffort()));
        return ApiResponse.ok(RequestId.from(request), result);
    }

    @PostMapping("/{id}/runs/{runId}/cancel")
    public ApiResponse<Map<String, Object>> cancelRun(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable UUID id,
            @PathVariable UUID runId,
            HttpServletRequest request) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        conversationService.cancelRun(principal.subjectId(), id, runId);
        return ApiResponse.ok(RequestId.from(request), Map.of("cancelled", true, "run_id", runId));
    }

    @GetMapping("/{id}/runs/{runId}/trace")
    public ApiResponse<List<AgentRun>> getRunTrace(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable UUID id,
            @PathVariable UUID runId,
            HttpServletRequest request) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        return ApiResponse.ok(
                RequestId.from(request),
                conversationService.getRunTrace(principal.subjectId(), id, runId));
    }

    private static ReasoningEffort parseEffort(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return ReasoningEffort.fromWire(raw.trim().toLowerCase());
        } catch (IllegalArgumentException ex) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "invalid reasoning_effort: " + raw);
        }
    }
}
