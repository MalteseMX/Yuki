package app.maltese.yuki.execution.workspace;

import app.maltese.yuki.domain.workspace.ObjectStoragePort;

import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Thread-safe in-memory {@link ObjectStoragePort} for unit tests and lightweight local dev without RustFS.
 */
public final class InMemoryObjectStorage implements ObjectStoragePort {

    private final ConcurrentHashMap<String, byte[]> store = new ConcurrentHashMap<>();

    @Override
    public void putObject(String key, byte[] content, String contentType) {
        store.put(key, content == null ? new byte[0] : content.clone());
    }

    @Override
    public Optional<byte[]> getObject(String key) {
        byte[] bytes = store.get(key);
        return bytes == null ? Optional.empty() : Optional.of(bytes.clone());
    }

    @Override
    public void deleteObject(String key) {
        if (key != null) {
            store.remove(key);
        }
    }
}
