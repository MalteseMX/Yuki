package app.maltese.yuki.execution.media;

import app.maltese.yuki.domain.media.MediaStoragePort;

import java.io.ByteArrayOutputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory {@link MediaStoragePort} implementation for unit tests and {@code yuki.workspace.storage=memory}.
 */
public final class InMemoryMediaStorage implements MediaStoragePort {

    private final Map<String, byte[]> objects = new ConcurrentHashMap<>();
    private final Map<String, Map<Integer, byte[]>> uploads = new ConcurrentHashMap<>();

    @Override
    public String initiateMultipartUpload(String key, String contentType) {
        String uploadId = "mem-upload-" + UUID.randomUUID();
        uploads.put(uploadId, new ConcurrentHashMap<>());
        return uploadId;
    }

    @Override
    public PresignedRequest presignUploadPart(String key, String uploadId, int partNumber, Duration ttl) {
        if (!uploads.containsKey(uploadId)) {
            throw new IllegalStateException("upload session not found: " + uploadId);
        }
        String url = "http://localhost:9000/yuki-media/" + encode(key)
                + "?uploadId=" + encode(uploadId)
                + "&partNumber=" + partNumber;
        return new PresignedRequest(url, Map.of());
    }

    /**
     * Test helper simulating a client's direct HTTP PUT to the presigned part URL.
     */
    public void putPartBytes(String uploadId, int partNumber, byte[] bytes) {
        Map<Integer, byte[]> parts = uploads.get(uploadId);
        if (parts == null) {
            throw new IllegalStateException("upload session not found: " + uploadId);
        }
        parts.put(partNumber, bytes == null ? new byte[0] : bytes.clone());
    }

    @Override
    public List<UploadedPart> listUploadedParts(String key, String uploadId) {
        Map<Integer, byte[]> parts = uploads.get(uploadId);
        if (parts == null) {
            return List.of();
        }
        return parts.entrySet().stream()
                .sorted(Comparator.comparingInt(Map.Entry::getKey))
                .map(e -> new UploadedPart(e.getKey(), "\"etag-" + e.getKey() + "\"", e.getValue().length))
                .toList();
    }

    @Override
    public void completeMultipartUpload(String key, String uploadId, List<UploadedPart> parts) {
        Map<Integer, byte[]> staged = uploads.remove(uploadId);
        if (staged == null) {
            throw new IllegalStateException("upload session not found: " + uploadId);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        parts.stream()
                .sorted(Comparator.comparingInt(UploadedPart::partNumber))
                .forEach(p -> {
                    byte[] chunk = staged.get(p.partNumber());
                    if (chunk == null) {
                        throw new IllegalStateException("missing part " + p.partNumber());
                    }
                    out.writeBytes(chunk);
                });
        objects.put(key, out.toByteArray());
    }

    @Override
    public void abortMultipartUpload(String key, String uploadId) {
        uploads.remove(uploadId);
    }

    @Override
    public String presignGetObject(String key, String filename, String contentType, Duration ttl) {
        return "http://localhost:9000/yuki-media/" + encode(key)
                + "?X-Amz-Expires=" + (ttl == null ? 900 : ttl.toSeconds());
    }

    @Override
    public Optional<byte[]> getObject(String key) {
        byte[] data = objects.get(key);
        return data == null ? Optional.empty() : Optional.of(data.clone());
    }

    @Override
    public void deleteObject(String key) {
        objects.remove(key);
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
