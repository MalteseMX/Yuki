package app.maltese.yuki.api.workspace;

import app.maltese.yuki.api.auth.AuthPrincipal;
import app.maltese.yuki.api.auth.AuthService;
import app.maltese.yuki.api.error.ApiException;
import app.maltese.yuki.api.error.ErrorCode;
import app.maltese.yuki.domain.workspace.WorkspaceFileContent;
import app.maltese.yuki.domain.workspace.WorkspaceFileSystem;
import app.maltese.yuki.domain.workspace.WorkspaceNode;
import app.maltese.yuki.domain.workspace.WorkspaceSearchHit;
import app.maltese.yuki.domain.workspace.WorkspaceTreeNode;
import app.maltese.yuki.execution.workspace.ManagedWorkspaceFileSystem;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/assistants/{assistantId}/workspace")
public final class WorkspaceController {

    private final AuthService authService;
    private final WorkspaceFileSystem fileSystem;

    public WorkspaceController(AuthService authService, WorkspaceFileSystem fileSystem) {
        this.authService = authService;
        this.fileSystem = fileSystem;
    }

    public record WriteFileRequest(@NotBlank String path, String content) {
    }

    public record MkdirRequest(@NotBlank String path) {
    }

    public record MoveRequest(@NotBlank String fromPath, @NotBlank String toPath) {
    }

    public record FileView(
            String path,
            String name,
            String mimeType,
            long sizeBytes,
            String etag,
            long version,
            Instant updatedAt,
            boolean isText,
            String content
    ) {
        static FileView from(WorkspaceFileContent fc) {
            WorkspaceNode n = fc.node();
            return new FileView(
                    n.path(),
                    n.name(),
                    n.mimeType(),
                    n.sizeBytes(),
                    n.etag(),
                    n.version(),
                    n.updatedAt(),
                    ManagedWorkspaceFileSystem.isTextMime(n.mimeType()),
                    fc.textContent());
        }
    }

    @GetMapping("/tree")
    public Map<String, List<WorkspaceTreeNode>> listTree(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable UUID assistantId,
            @RequestParam(value = "path", defaultValue = "") String path,
            @RequestParam(value = "depth", defaultValue = "2") int depth) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        return Map.of("items", fileSystem.listTree(principal.subjectId(), assistantId, path, depth));
    }

    @GetMapping("/file")
    public FileView readFile(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable UUID assistantId,
            @RequestParam("path") String path) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        WorkspaceFileContent content = translate(() -> fileSystem.readFile(principal.subjectId(), assistantId, path))
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "file not found: " + path));
        return FileView.from(content);
    }

    @PutMapping("/file")
    public WorkspaceNode writeFile(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @PathVariable UUID assistantId,
            @Valid @RequestBody WriteFileRequest body) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        String expectedEtag = cleanEtag(ifMatch);
        return translate(() -> fileSystem.writeTextFile(
                principal.subjectId(), assistantId, body.path(),
                body.content() == null ? "" : body.content(), expectedEtag));
    }

    @PostMapping("/mkdir")
    public WorkspaceNode mkdir(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable UUID assistantId,
            @Valid @RequestBody MkdirRequest body) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        return translate(() -> fileSystem.mkdir(principal.subjectId(), assistantId, body.path()));
    }

    @PostMapping("/move")
    public WorkspaceNode move(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable UUID assistantId,
            @Valid @RequestBody MoveRequest body) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        return translate(() -> fileSystem.move(principal.subjectId(), assistantId, body.fromPath(), body.toPath()));
    }

    @DeleteMapping("/node")
    public Map<String, Object> deleteNode(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable UUID assistantId,
            @RequestParam("path") String path,
            @RequestParam(value = "recursive", defaultValue = "false") boolean recursive) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        int deleted = translate(() -> fileSystem.delete(principal.subjectId(), assistantId, path, recursive));
        return Map.of("path", path, "deletedCount", deleted);
    }

    @GetMapping("/search")
    public Map<String, List<WorkspaceSearchHit>> search(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable UUID assistantId,
            @RequestParam("q") String query,
            @RequestParam(value = "limit", defaultValue = "30") int limit) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        return Map.of("items", fileSystem.search(principal.subjectId(), assistantId, query, limit));
    }

    @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public WorkspaceNode upload(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable UUID assistantId,
            @RequestParam("path") String path,
            @RequestParam("file") MultipartFile file) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        if (file == null || file.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "uploaded file must not be empty");
        }
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException ex) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR, "failed to read uploaded file");
        }
        return translate(() -> fileSystem.writeBinaryFile(
                principal.subjectId(), assistantId, path, bytes, file.getContentType(), null));
    }

    @GetMapping("/download")
    public ResponseEntity<byte[]> download(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable UUID assistantId,
            @RequestParam("path") String path) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        WorkspaceFileContent content = translate(() -> fileSystem.readFile(principal.subjectId(), assistantId, path))
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "file not found: " + path));
        MediaType mediaType;
        try {
            mediaType = MediaType.parseMediaType(content.node().mimeType());
        } catch (RuntimeException ex) {
            mediaType = MediaType.APPLICATION_OCTET_STREAM;
        }
        ContentDisposition disposition = ContentDisposition.attachment()
                .filename(content.node().name(), StandardCharsets.UTF_8)
                .build();
        return ResponseEntity.ok()
                .contentType(mediaType)
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .header(HttpHeaders.ETAG, "\"" + content.node().etag() + "\"")
                .body(content.bytes());
    }

    private static String cleanEtag(String ifMatch) {
        if (ifMatch == null || ifMatch.isBlank()) {
            return null;
        }
        String trimmed = ifMatch.trim();
        if (trimmed.startsWith("W/")) {
            trimmed = trimmed.substring(2).trim();
        }
        if (trimmed.startsWith("\"") && trimmed.endsWith("\"") && trimmed.length() >= 2) {
            trimmed = trimmed.substring(1, trimmed.length() - 1);
        }
        return trimmed.isBlank() ? null : trimmed;
    }

    private static <T> T translate(java.util.function.Supplier<T> action) {
        try {
            return action.get();
        } catch (IllegalArgumentException ex) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, ex.getMessage());
        } catch (IllegalStateException ex) {
            String msg = ex.getMessage() == null ? "conflict" : ex.getMessage();
            String lower = msg.toLowerCase(Locale.ROOT);
            if (lower.contains("not found")) {
                throw new ApiException(ErrorCode.NOT_FOUND, msg);
            }
            if (lower.contains("etag mismatch") || lower.contains("already exists") || lower.contains("not empty")) {
                throw new ApiException(ErrorCode.CONFLICT, msg);
            }
            throw new ApiException(ErrorCode.VALIDATION_ERROR, msg);
        }
    }
}
