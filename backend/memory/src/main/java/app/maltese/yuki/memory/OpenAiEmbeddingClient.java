package app.maltese.yuki.memory;

import app.maltese.yuki.common.crypto.Hashing;
import app.maltese.yuki.domain.memory.EmbeddingPort;
import app.maltese.yuki.domain.shared.RawJson;
import com.openai.client.OpenAIClient;
import com.openai.client.okhttp.OpenAIOkHttpClient;
import com.openai.core.JsonValue;
import com.openai.core.ObjectMappers;
import com.openai.models.embeddings.CreateEmbeddingResponse;
import com.openai.models.embeddings.Embedding;
import com.openai.models.embeddings.EmbeddingCreateParams;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * Embedding client backed by the official OpenAI Java SDK ({@code com.openai:openai-java})
 * with SHA-256 vector caching, batched embedding requests, and race-free dynamic client hot-reloading.
 */
public final class OpenAiEmbeddingClient implements EmbeddingPort, AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(OpenAiEmbeddingClient.class);
    private static final int MAX_BATCH_SIZE = 128;

    public record EmbeddingConfig(
            String baseUrl,
            String apiKey,
            String model,
            int dimensions,
            RawJson modelMetadata) {
        public EmbeddingConfig(String baseUrl, String apiKey, String model, int dimensions) {
            this(baseUrl, apiKey, model, dimensions, RawJson.EMPTY_OBJECT);
        }

        public EmbeddingConfig {
            baseUrl = baseUrl == null ? "" : baseUrl.trim();
            apiKey = apiKey == null ? "" : apiKey.trim();
            model = (model == null || model.isBlank()) ? "text-embedding-3-small" : model.trim();
            dimensions = dimensions > 0 ? dimensions : 1536;
            modelMetadata = modelMetadata == null ? RawJson.EMPTY_OBJECT : modelMetadata;
        }
    }

    /**
     * Reference-counted wrapper so hot-reloading config retires the previous client and closes it
     * only once all in-flight HTTP calls using it have completed.
     */
    private static final class RefCountedClient {
        final OpenAIClient client;
        final boolean managed;
        private final AtomicInteger inFlight = new AtomicInteger(0);
        private final AtomicBoolean retired = new AtomicBoolean(false);
        private final AtomicBoolean closed = new AtomicBoolean(false);

        RefCountedClient(OpenAIClient client, boolean managed) {
            this.client = client;
            this.managed = managed;
        }

        boolean acquire() {
            while (true) {
                if (retired.get()) {
                    return false;
                }
                int cur = inFlight.get();
                if (inFlight.compareAndSet(cur, cur + 1)) {
                    if (retired.get()) {
                        release();
                        return false;
                    }
                    return true;
                }
            }
        }

        void release() {
            if (inFlight.decrementAndGet() == 0 && retired.get()) {
                closeOnce();
            }
        }

        void retire() {
            retired.set(true);
            if (inFlight.get() == 0) {
                closeOnce();
            }
        }

        private void closeOnce() {
            if (managed && closed.compareAndSet(false, true)) {
                try {
                    client.close();
                } catch (RuntimeException ex) {
                    log.debug("Failed to close OpenAI embedding client: {}", ex.getMessage());
                }
            }
        }
    }

    private final RefCountedClient fixedClient;
    private final Supplier<EmbeddingConfig> configSupplier;
    private final EmbeddingCachePort cache;

    private volatile String cachedClientKey;
    private volatile RefCountedClient dynamicClient;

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
        this(client, model, dimensions, RawJson.EMPTY_OBJECT, cache);
    }

    public OpenAiEmbeddingClient(
            OpenAIClient client,
            String model,
            int dimensions,
            RawJson modelMetadata,
            EmbeddingCachePort cache) {
        this.fixedClient = client == null ? null : new RefCountedClient(client, true);
        this.configSupplier = () -> new EmbeddingConfig("", "fixed", model, dimensions, modelMetadata);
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
        String normalized = text.trim();
        String cacheKey = sha256Hex(cfg.model() + ":" + cfg.dimensions() + ":" + normalized);
        Optional<float[]> cached = cache.get(cacheKey);
        if (cached.isPresent()) {
            return cached;
        }
        RefCountedClient lease = acquireClient(cfg);
        if (lease == null) {
            return Optional.empty();
        }
        try {
            EmbeddingCreateParams.Builder builder = EmbeddingCreateParams.builder()
                    .model(cfg.model())
                    .input(normalized)
                    .dimensions(cfg.dimensions());
            applyModelMetadata(builder, cfg.modelMetadata());
            CreateEmbeddingResponse response = lease.client.embeddings().create(builder.build());
            if (response.data().isEmpty()) {
                return Optional.empty();
            }
            float[] vector = toFloatArray(response.data().get(0).embedding());
            cache.put(cacheKey, vector);
            return Optional.of(vector);
        } catch (RuntimeException ex) {
            log.warn("OpenAI embedding request failed (falling back to exact/keyword graph search): {}", ex.getMessage());
            return Optional.empty();
        } finally {
            lease.release();
        }
    }

    @Override
    public List<Optional<float[]>> embedBatch(List<String> texts) {
        if (texts == null || texts.isEmpty()) {
            return List.of();
        }
        EmbeddingConfig cfg = configSupplier == null ? null : configSupplier.get();
        if (cfg == null) {
            return texts.stream().map(t -> Optional.<float[]>empty()).toList();
        }

        List<Optional<float[]>> results = new ArrayList<>(texts.size());
        Map<String, String> missingKeyByText = new LinkedHashMap<>();
        List<String> normalizedPerSlot = new ArrayList<>(texts.size());

        for (String raw : texts) {
            if (raw == null || raw.isBlank()) {
                normalizedPerSlot.add(null);
                results.add(Optional.empty());
                continue;
            }
            String normalized = raw.trim();
            normalizedPerSlot.add(normalized);
            String cacheKey = sha256Hex(cfg.model() + ":" + cfg.dimensions() + ":" + normalized);
            Optional<float[]> cached = cache.get(cacheKey);
            if (cached.isPresent()) {
                results.add(cached);
            } else {
                results.add(Optional.empty());
                missingKeyByText.putIfAbsent(normalized, cacheKey);
            }
        }

        if (missingKeyByText.isEmpty()) {
            return List.copyOf(results);
        }

        RefCountedClient lease = acquireClient(cfg);
        if (lease == null) {
            return List.copyOf(results);
        }
        Map<String, float[]> fetchedByText = new LinkedHashMap<>();
        try {
            List<String> uniqueMissing = new ArrayList<>(missingKeyByText.keySet());
            for (int start = 0; start < uniqueMissing.size(); start += MAX_BATCH_SIZE) {
                List<String> chunk = uniqueMissing.subList(start, Math.min(uniqueMissing.size(), start + MAX_BATCH_SIZE));
                EmbeddingCreateParams.Builder builder = EmbeddingCreateParams.builder()
                        .model(cfg.model())
                        .dimensions(cfg.dimensions());
                applyModelMetadata(builder, cfg.modelMetadata());
                if (chunk.size() == 1) {
                    builder.input(chunk.get(0));
                } else {
                    builder.inputOfArrayOfStrings(chunk);
                }
                CreateEmbeddingResponse response = lease.client.embeddings().create(builder.build());
                for (Embedding emb : response.data()) {
                    int idx = (int) emb.index();
                    if (idx >= 0 && idx < chunk.size()) {
                        String text = chunk.get(idx);
                        float[] vector = toFloatArray(emb.embedding());
                        fetchedByText.put(text, vector);
                        String cacheKey = missingKeyByText.get(text);
                        if (cacheKey != null) {
                            cache.put(cacheKey, vector);
                        }
                    }
                }
            }
        } catch (RuntimeException ex) {
            log.warn("OpenAI batch embedding request failed (falling back to exact/keyword graph search): {}", ex.getMessage());
        } finally {
            lease.release();
        }

        for (int i = 0; i < texts.size(); i++) {
            if (results.get(i).isEmpty()) {
                String norm = normalizedPerSlot.get(i);
                if (norm != null) {
                    float[] vec = fetchedByText.get(norm);
                    if (vec != null) {
                        results.set(i, Optional.of(vec));
                    }
                }
            }
        }
        return List.copyOf(results);
    }

    private RefCountedClient acquireClient(EmbeddingConfig cfg) {
        if (fixedClient != null) {
            return fixedClient.acquire() ? fixedClient : null;
        }
        if (cfg.apiKey().isBlank()) {
            return null;
        }
        String key = cfg.baseUrl() + "|" + cfg.apiKey();
        for (int attempt = 0; attempt < 3; attempt++) {
            RefCountedClient current = dynamicClient;
            if (key.equals(cachedClientKey) && current != null && current.acquire()) {
                return current;
            }
            synchronized (this) {
                current = dynamicClient;
                if (key.equals(cachedClientKey) && current != null && current.acquire()) {
                    return current;
                }
                RefCountedClient old = dynamicClient;
                OpenAIOkHttpClient.Builder builder = OpenAIOkHttpClient.builder().apiKey(cfg.apiKey());
                if (!cfg.baseUrl().isBlank()) {
                    builder.baseUrl(cfg.baseUrl());
                }
                RefCountedClient next = new RefCountedClient(builder.build(), true);
                dynamicClient = next;
                cachedClientKey = key;
                if (old != null) {
                    old.retire();
                }
                if (next.acquire()) {
                    return next;
                }
            }
        }
        return null;
    }

    private static float[] toFloatArray(List<Float> raw) {
        float[] vector = new float[raw.size()];
        for (int i = 0; i < raw.size(); i++) {
            vector[i] = raw.get(i);
        }
        return vector;
    }

    @Override
    public void close() {
        if (fixedClient != null) {
            fixedClient.retire();
        }
        RefCountedClient dyn = dynamicClient;
        if (dyn != null) {
            dyn.retire();
        }
    }

    @SuppressWarnings("unchecked")
    private static void applyModelMetadata(EmbeddingCreateParams.Builder builder, RawJson metadata) {
        if (metadata == null) {
            return;
        }
        String raw = metadata.raw();
        if (raw == null || raw.isBlank() || "{}".equals(raw.trim())) {
            return;
        }
        try {
            Map<String, Object> parsed = ObjectMappers.jsonMapper().readValue(raw, Map.class);
            if (parsed == null) {
                return;
            }
            Object extraBody = parsed.get("extraBody");
            if (extraBody instanceof Map<?, ?> extraMap) {
                for (Map.Entry<?, ?> entry : extraMap.entrySet()) {
                    if (entry.getKey() instanceof String key
                            && !key.isBlank()
                            && !"model".equals(key)
                            && !"input".equals(key)
                            && !"dimensions".equals(key)
                            && !"encoding_format".equals(key)) {
                        builder.putAdditionalBodyProperty(key, JsonValue.from(entry.getValue()));
                    }
                }
            }
            Object provider = parsed.get("provider");
            if (provider instanceof Map<?, ?> providerMap && !providerMap.isEmpty()) {
                builder.putAdditionalBodyProperty("provider", JsonValue.from(providerMap));
            }
        } catch (Exception ex) {
            log.debug("Ignoring malformed embedding model metadata: {}", ex.getMessage());
        }
    }

    public static String sha256Hex(String input) {
        return Hashing.sha256Hex(input);
    }
}
