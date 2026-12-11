package app.maltese.yuki.memory;

import app.maltese.yuki.domain.memory.EmbeddingPort;
import com.openai.client.OpenAIClient;
import com.openai.client.okhttp.OpenAIOkHttpClient;
import com.openai.models.embeddings.CreateEmbeddingResponse;
import com.openai.models.embeddings.EmbeddingCreateParams;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;

/**
 * Embedding client backed by the official OpenAI Java SDK ({@code com.openai:openai-java})
 * with SHA-256 vector caching.
 */
public final class OpenAiEmbeddingClient implements EmbeddingPort, AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(OpenAiEmbeddingClient.class);

    private final OpenAIClient client;
    private final String model;
    private final int dimensions;
    private final EmbeddingCachePort cache;

    public OpenAiEmbeddingClient(
            String baseUrl,
            String apiKey,
            String model,
            int dimensions,
            EmbeddingCachePort cache) {
        OpenAIOkHttpClient.Builder builder = OpenAIOkHttpClient.builder()
                .apiKey(apiKey);
        if (baseUrl != null && !baseUrl.isBlank()) {
            builder.baseUrl(baseUrl.trim());
        }
        this.client = builder.build();
        this.model = (model == null || model.isBlank()) ? "text-embedding-3-small" : model.trim();
        this.dimensions = dimensions > 0 ? dimensions : 1536;
        this.cache = cache == null ? EmbeddingCachePort.noop() : cache;
    }

    public OpenAiEmbeddingClient(OpenAIClient client, String model, int dimensions, EmbeddingCachePort cache) {
        this.client = client;
        this.model = (model == null || model.isBlank()) ? "text-embedding-3-small" : model.trim();
        this.dimensions = dimensions > 0 ? dimensions : 1536;
        this.cache = cache == null ? EmbeddingCachePort.noop() : cache;
    }

    @Override
    public Optional<float[]> embed(String text) {
        if (text == null || text.isBlank() || client == null) {
            return Optional.empty();
        }
        String normalized = text.trim();
        String cacheKey = sha256Hex(model + ":" + dimensions + ":" + normalized);
        Optional<float[]> cached = cache.get(cacheKey);
        if (cached.isPresent()) {
            return cached;
        }
        try {
            EmbeddingCreateParams params = EmbeddingCreateParams.builder()
                    .model(model)
                    .input(normalized)
                    .dimensions(dimensions)
                    .build();
            CreateEmbeddingResponse response = client.embeddings().create(params);
            if (response.data().isEmpty()) {
                return Optional.empty();
            }
            List<Float> raw = response.data().get(0).embedding();
            float[] vector = new float[raw.size()];
            for (int i = 0; i < raw.size(); i++) {
                vector[i] = raw.get(i);
            }
            cache.put(cacheKey, vector);
            return Optional.of(vector);
        } catch (RuntimeException ex) {
            log.warn("OpenAI embedding request failed (falling back to BM25): {}", ex.getMessage());
            return Optional.empty();
        }
    }

    @Override
    public void close() {
        if (client != null) {
            client.close();
        }
    }

    public static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
