package app.maltese.yuki.domain.media;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * S3-compatible multipart presigned upload & download port (implemented via AWS SDK v2 against RustFS in {@code execution}).
 */
public interface MediaStoragePort {

    record PresignedRequest(String url, Map<String, String> headers) {
        public PresignedRequest {
            headers = headers == null ? Map.of() : Map.copyOf(headers);
        }
    }

    record UploadedPart(int partNumber, String etag, long sizeBytes) {
    }

    String initiateMultipartUpload(String key, String contentType);

    PresignedRequest presignUploadPart(String key, String uploadId, int partNumber, Duration ttl);

    List<UploadedPart> listUploadedParts(String key, String uploadId);

    void completeMultipartUpload(String key, String uploadId, List<UploadedPart> parts);

    void abortMultipartUpload(String key, String uploadId);

    String presignGetObject(String key, String filename, String contentType, Duration ttl);

    Optional<byte[]> getObject(String key);

    void deleteObject(String key);
}
