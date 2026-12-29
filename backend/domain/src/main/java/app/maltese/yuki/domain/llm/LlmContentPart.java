package app.maltese.yuki.domain.llm;

import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.util.UUID;

/**
 * Single multimodal content part inside a message item.
 *
 * <p>Platform invariant: outbound {@code input_image} must use a Base64 {@code data:image/...} URI.
 */
public record LlmContentPart(
        String type,
        String text,
        String imageUrl,
        String detail,
        UUID assetId,
        String filename,
        String mimeType
) {

    public LlmContentPart {
        DomainPreconditions.requireNonBlank(type, "type");
    }

    public static LlmContentPart inputText(String text) {
        return new LlmContentPart("input_text", text == null ? "" : text, null, null, null, null, null);
    }

    public static LlmContentPart outputText(String text) {
        return new LlmContentPart("output_text", text == null ? "" : text, null, null, null, null, null);
    }

    public static LlmContentPart inputImageDataUri(String dataUri, String detail) {
        if (dataUri == null || !dataUri.startsWith("data:image/")) {
            throw new IllegalArgumentException("input_image must be a data:image/ Base64 URI");
        }
        return new LlmContentPart("input_image", null, dataUri, detail == null ? "auto" : detail, null, null, null);
    }

    public static LlmContentPart inputImageAsset(UUID assetId, String detail, String filename, String mimeType) {
        DomainPreconditions.requireNonNull(assetId, "assetId");
        return new LlmContentPart(
                "input_image",
                null,
                null,
                detail == null || detail.isBlank() ? "auto" : detail,
                assetId,
                filename,
                mimeType);
    }
}
