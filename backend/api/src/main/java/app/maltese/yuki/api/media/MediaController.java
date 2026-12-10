package app.maltese.yuki.api.media;

import app.maltese.yuki.api.auth.AuthPrincipal;
import app.maltese.yuki.api.auth.AuthService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/media")
public final class MediaController {

    private final AuthService authService;
    private final MediaService mediaService;

    public MediaController(AuthService authService, MediaService mediaService) {
        this.authService = authService;
        this.mediaService = mediaService;
    }

    public record InitUploadRequest(
            @NotBlank String filename,
            String mimeType,
            long sizeBytes
    ) {
    }

    @PostMapping("/uploads/init")
    public MediaService.UploadSessionView initUpload(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @Valid @RequestBody InitUploadRequest body) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        return mediaService.initUpload(principal.subjectId(), body.filename(), body.mimeType(), body.sizeBytes());
    }

    @PostMapping("/uploads/{assetId}/parts/{partNumber}")
    public MediaService.SignedPartView presignPart(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable UUID assetId,
            @PathVariable int partNumber) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        return mediaService.presignPart(principal.subjectId(), assetId, partNumber);
    }

    @PostMapping("/uploads/{assetId}/complete")
    public MediaService.MediaAssetView completeUpload(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable UUID assetId) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        return mediaService.completeUpload(principal.subjectId(), assetId);
    }

    @DeleteMapping("/uploads/{assetId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void abortUpload(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable UUID assetId) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        mediaService.abortUpload(principal.subjectId(), assetId);
    }

    @GetMapping("/{assetId}/url")
    public MediaService.MediaDownloadUrlsView getDownloadUrl(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable UUID assetId) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        return mediaService.getDownloadUrls(principal.subjectId(), assetId);
    }
}
