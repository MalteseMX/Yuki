package app.maltese.yuki.domain.agent;

import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.util.Locale;

/**
 * Hydrated multimodal payload (image, PDF/document file, or audio) encoded as a Base64 Data URI
 * ready for outbound Responses API serialization.
 */
public record HydratedMedia(
        String mimeType,
        String filename,
        String dataUri
) {

    public HydratedMedia {
        DomainPreconditions.requireNonBlank(mimeType, "mimeType");
        DomainPreconditions.requireNonBlank(dataUri, "dataUri");
        if (!dataUri.startsWith("data:")) {
            throw new IllegalArgumentException("Hydrated media must use a Base64 data: URI");
        }
        mimeType = mimeType.trim().toLowerCase(Locale.ROOT);
        filename = filename == null ? "" : filename.trim();
    }

    public static HydratedMedia fromDataUri(String dataUri, String filename) {
        DomainPreconditions.requireNonBlank(dataUri, "dataUri");
        String mime = "application/octet-stream";
        if (dataUri.startsWith("data:")) {
            int semi = dataUri.indexOf(';');
            int comma = dataUri.indexOf(',');
            int end = semi > 5 ? semi : comma;
            if (end > 5) {
                mime = dataUri.substring(5, end).trim().toLowerCase(Locale.ROOT);
            }
        }
        return new HydratedMedia(mime, filename, dataUri);
    }

    public boolean isImage() {
        return mimeType.startsWith("image/");
    }

    public boolean isAudio() {
        return mimeType.startsWith("audio/");
    }

    public String contentPartType() {
        if (isImage()) {
            return "input_image";
        }
        if (isAudio()) {
            return "input_audio";
        }
        return "input_file";
    }
}
