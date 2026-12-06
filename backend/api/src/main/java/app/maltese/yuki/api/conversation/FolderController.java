package app.maltese.yuki.api.conversation;

import app.maltese.yuki.api.auth.AuthPrincipal;
import app.maltese.yuki.api.auth.AuthService;
import app.maltese.yuki.api.response.ApiResponse;
import app.maltese.yuki.api.web.RequestId;
import app.maltese.yuki.domain.conversation.Folder;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/folders")
public final class FolderController {

    private final AuthService authService;
    private final ConversationService conversationService;

    public FolderController(AuthService authService, ConversationService conversationService) {
        this.authService = authService;
        this.conversationService = conversationService;
    }

    public record CreateFolderRequest(@NotBlank String name, String icon, Integer sortOrder) {
    }

    public record UpdateFolderRequest(String name, String icon, Integer sortOrder) {
    }

    @GetMapping
    public ApiResponse<List<Folder>> listFolders(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            HttpServletRequest request) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        return ApiResponse.ok(RequestId.from(request), conversationService.listFolders(principal.subjectId()));
    }

    @PostMapping
    public ApiResponse<Folder> createFolder(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @Valid @RequestBody CreateFolderRequest body,
            HttpServletRequest request) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        Folder created = conversationService.createFolder(
                principal.subjectId(),
                body.name(),
                body.icon() == null ? "" : body.icon(),
                body.sortOrder() == null ? 0 : body.sortOrder());
        return ApiResponse.ok(RequestId.from(request), created);
    }

    @PatchMapping("/{folderId}")
    public ApiResponse<Folder> updateFolder(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable UUID folderId,
            @RequestBody UpdateFolderRequest body,
            HttpServletRequest request) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        Folder updated = conversationService.updateFolder(
                principal.subjectId(), folderId, body.name(), body.icon(), body.sortOrder());
        return ApiResponse.ok(RequestId.from(request), updated);
    }

    @DeleteMapping("/{folderId}")
    public ApiResponse<Map<String, Object>> deleteFolder(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable UUID folderId,
            HttpServletRequest request) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        conversationService.deleteFolder(principal.subjectId(), folderId);
        return ApiResponse.ok(RequestId.from(request), Map.of("deleted", true));
    }
}
