package app.maltese.yuki.domain.tool;

import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.util.Locale;
import java.util.UUID;

/**
 * Reference to a persisted or ephemeral multimodal artifact (image, PDF, audio) produced by a tool
 * for direct inspection in the model's {@code function_call_output}.
 */
public record InspectMediaRef(
        UUID assetId,
        String mimeType,
        String filename,
        String detail
) {

    public InspectMediaRef {
        DomainPreconditions.requireNonNull(assetId, "assetId");
        mimeType = (mimeType == null || mimeType.isBlank())
                ? "image/jpeg"
                : mimeType.trim().toLowerCase(Locale.ROOT);
        filename = filename == null ? "" : filename.trim();
        detail = (detail == null || detail.isBlank()) ? "auto" : detail.trim();
    }

    public static InspectMediaRef of(UUID assetId, String mimeType, String filename) {
        return new InspectMediaRef(assetId, mimeType, filename, "auto");
    }
}
