package app.maltese.yuki.domain.llm;

import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.util.Locale;
import java.util.UUID;

/**
 * Single multimodal content part inside a message or function_call_output item.
 *
 * <p>Platform invariant: outbound multimodal parts must use Base64 {@code data:...} URIs
 * rather than external or internal S3 URLs.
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

    public static LlmContentPart inputFileDataUri(String dataUri, String filename, String mimeType) {
        if (dataUri == null || !dataUri.startsWith("data:")) {
            throw new IllegalArgumentException("input_file must be a Base64 data: URI");
        }
        return new LlmContentPart("input_file", null, dataUri, null, null, filename, mimeType);
    }

    public static LlmContentPart inputFileAsset(UUID assetId, String filename, String mimeType) {
        DomainPreconditions.requireNonNull(assetId, "assetId");
        return new LlmContentPart("input_file", null, null, null, assetId, filename, mimeType);
    }

    public static LlmContentPart inputAudioDataUri(String dataUri, String filename, String mimeType) {
        if (dataUri == null || !dataUri.startsWith("data:audio/")) {
            throw new IllegalArgumentException("input_audio must be a data:audio/ Base64 URI");
        }
        return new LlmContentPart("input_audio", null, dataUri, null, null, filename, mimeType);
    }

    public static LlmContentPart inputAudioAsset(UUID assetId, String filename, String mimeType) {
        DomainPreconditions.requireNonNull(assetId, "assetId");
        return new LlmContentPart("input_audio", null, null, null, assetId, filename, mimeType);
    }

    public static LlmContentPart inputMediaAsset(UUID assetId, String mimeType, String filename, String detail) {
        String normalized = mimeType == null ? "" : mimeType.trim().toLowerCase(Locale.ROOT);
        if (normalized.startsWith("image/")) {
            return inputImageAsset(assetId, detail, filename, normalized);
        }
        if (normalized.startsWith("audio/")) {
            return inputAudioAsset(assetId, filename, normalized);
        }
        return inputFileAsset(assetId, filename, normalized.isEmpty() ? "application/octet-stream" : normalized);
    }

    public static LlmContentPart inputMediaDataUri(String mimeType, String filename, String dataUri, String detail) {
        String normalized = mimeType == null ? "" : mimeType.trim().toLowerCase(Locale.ROOT);
        if (normalized.startsWith("image/")) {
            return inputImageDataUri(dataUri, detail);
        }
        if (normalized.startsWith("audio/")) {
            return inputAudioDataUri(dataUri, filename, normalized);
        }
        return inputFileDataUri(dataUri, filename, normalized.isEmpty() ? "application/octet-stream" : normalized);
    }

    public boolean isMultimodalInput() {
        return "input_image".equals(type) || "input_file".equals(type) || "input_audio".equals(type);
    }
}
