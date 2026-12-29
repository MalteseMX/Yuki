package app.maltese.yuki.api.media;

import app.maltese.yuki.api.auth.AccessLevel;
import app.maltese.yuki.api.auth.AuthPrincipal;
import app.maltese.yuki.api.auth.RequireAuth;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/media")
@RequireAuth(AccessLevel.USER)
public final class MediaController {

    private final MediaService mediaService;

    public MediaController(MediaService mediaService) {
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
            AuthPrincipal principal,
            @Valid @RequestBody InitUploadRequest body) {
        return mediaService.initUpload(principal.subjectId(), body.filename(), body.mimeType(), body.sizeBytes());
    }

    @PostMapping("/uploads/{assetId}/parts/{partNumber}")
    public MediaService.SignedPartView presignPart(
            AuthPrincipal principal,
            @PathVariable UUID assetId,
            @PathVariable int partNumber) {
        return mediaService.presignPart(principal.subjectId(), assetId, partNumber);
    }

    @PostMapping("/uploads/{assetId}/complete")
    public MediaService.MediaAssetView completeUpload(
            AuthPrincipal principal,
            @PathVariable UUID assetId) {
        return mediaService.completeUpload(principal.subjectId(), assetId);
    }

    @DeleteMapping("/uploads/{assetId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void abortUpload(AuthPrincipal principal, @PathVariable UUID assetId) {
        mediaService.abortUpload(principal.subjectId(), assetId);
    }

    @GetMapping("/{assetId}/url")
    public MediaService.MediaDownloadUrlsView getDownloadUrl(
            AuthPrincipal principal,
            @PathVariable UUID assetId) {
        return mediaService.getDownloadUrls(principal.subjectId(), assetId);
    }
}
