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
import java.util.function.Supplier;

/**
 * Embedding client backed by the official OpenAI Java SDK ({@code com.openai:openai-java})
 * with SHA-256 vector caching and optional dynamic provider/model hot-reloading.
 */
public final class OpenAiEmbeddingClient implements EmbeddingPort, AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(OpenAiEmbeddingClient.class);

    public record EmbeddingConfig(String baseUrl, String apiKey, String model, int dimensions) {
        public EmbeddingConfig {
            baseUrl = baseUrl == null ? "" : baseUrl.trim();
            apiKey = apiKey == null ? "" : apiKey.trim();
            model = (model == null || model.isBlank()) ? "text-embedding-3-small" : model.trim();
            dimensions = dimensions > 0 ? dimensions : 1536;
        }
    }

    private final OpenAIClient fixedClient;
    private final Supplier<EmbeddingConfig> configSupplier;
    private final EmbeddingCachePort cache;

    private volatile String cachedClientKey;
    private volatile OpenAIClient dynamicClient;

    public OpenAiEmbeddingClient(
            String baseUrl,
            String apiKey,
            String model,
            int dimensions,
            EmbeddingCachePort cache) {
        this(() -> new EmbeddingConfig(baseUrl, apiKey, model, dimensions), cache);
    }

    public OpenAiEmbeddingClient(Supplier<EmbeddingConfig> configSupplier, EmbeddingCachePort cache) {
        this.fixedClient = null;
        this.configSupplier = configSupplier;
        this.cache = cache == null ? EmbeddingCachePort.noop() : cache;
    }

    public OpenAiEmbeddingClient(OpenAIClient client, String model, int dimensions, EmbeddingCachePort cache) {
        this.fixedClient = client;
        this.configSupplier = () -> new EmbeddingConfig("", "fixed", model, dimensions);
        this.cache = cache == null ? EmbeddingCachePort.noop() : cache;
    }

    @Override
    public Optional<float[]> embed(String text) {
        if (text == null || text.isBlank()) {
            return Optional.empty();
        }
        EmbeddingConfig cfg = configSupplier == null ? null : configSupplier.get();
        if (cfg == null) {
            return Optional.empty();
        }
        OpenAIClient client = resolveClient(cfg);
        if (client == null) {
            return Optional.empty();
        }
        String normalized = text.trim();
        String cacheKey = sha256Hex(cfg.model() + ":" + cfg.dimensions() + ":" + normalized);
        Optional<float[]> cached = cache.get(cacheKey);
        if (cached.isPresent()) {
            return cached;
        }
        try {
            EmbeddingCreateParams params = EmbeddingCreateParams.builder()
                    .model(cfg.model())
                    .input(normalized)
                    .dimensions(cfg.dimensions())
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
            log.warn("OpenAI embedding request failed (falling back to exact/keyword graph search): {}", ex.getMessage());
            return Optional.empty();
        }
    }

    private OpenAIClient resolveClient(EmbeddingConfig cfg) {
        if (fixedClient != null) {
            return fixedClient;
        }
        if (cfg.apiKey().isBlank()) {
            return null;
        }
        String key = cfg.baseUrl() + "|" + cfg.apiKey();
        if (key.equals(cachedClientKey) && dynamicClient != null) {
            return dynamicClient;
        }
        synchronized (this) {
            if (key.equals(cachedClientKey) && dynamicClient != null) {
                return dynamicClient;
            }
            OpenAIClient old = dynamicClient;
            OpenAIOkHttpClient.Builder builder = OpenAIOkHttpClient.builder().apiKey(cfg.apiKey());
            if (!cfg.baseUrl().isBlank()) {
                builder.baseUrl(cfg.baseUrl());
            }
            dynamicClient = builder.build();
            cachedClientKey = key;
            if (old != null) {
                try {
                    old.close();
                } catch (RuntimeException ignored) {
                }
            }
            return dynamicClient;
        }
    }

    @Override
    public void close() {
        if (fixedClient != null) {
            fixedClient.close();
        }
        OpenAIClient dyn = dynamicClient;
        if (dyn != null) {
            dyn.close();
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
