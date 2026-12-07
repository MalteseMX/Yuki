package app.maltese.yuki.domain.workspace;

import java.util.Optional;

/**
 * S3-compatible object storage port (implemented with AWS SDK v2 against RustFS in {@code execution}).
 */
public interface ObjectStoragePort {

    void putObject(String key, byte[] content, String contentType);

    Optional<byte[]> getObject(String key);

    void deleteObject(String key);
}
