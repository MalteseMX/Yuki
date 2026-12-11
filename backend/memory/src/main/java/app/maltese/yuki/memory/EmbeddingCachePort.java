package app.maltese.yuki.memory;

import java.util.Optional;

/**
 * Optional cache port (backed by Redis 24h {@code yuki:{env}:embed:cache:{sha256}} in {@code worker})
 * avoiding duplicate OpenAI Embedding API billing for identical texts.
 */
public interface EmbeddingCachePort {

    Optional<float[]> get(String sha256Hex);

    void put(String sha256Hex, float[] vector);

    static EmbeddingCachePort noop() {
        return new EmbeddingCachePort() {
            @Override
            public Optional<float[]> get(String sha256Hex) {
                return Optional.empty();
            }

            @Override
            public void put(String sha256Hex, float[] vector) {
            }
        };
    }
}
