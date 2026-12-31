package app.maltese.yuki.memory;

import app.maltese.yuki.domain.shared.RawJson;
import com.openai.client.OpenAIClient;
import com.openai.core.JsonValue;
import com.openai.models.embeddings.CreateEmbeddingResponse;
import com.openai.models.embeddings.Embedding;
import com.openai.models.embeddings.EmbeddingCreateParams;
import com.openai.services.blocking.EmbeddingService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OpenAiEmbeddingClientTest {

    @Test
    void invokesOpenAiSdkAndCachesResultByContentHash() {
        OpenAIClient sdkClient = mock(OpenAIClient.class);
        EmbeddingService embeddingService = mock(EmbeddingService.class);
        when(sdkClient.embeddings()).thenReturn(embeddingService);

        CreateEmbeddingResponse response = mock(CreateEmbeddingResponse.class);
        Embedding embedding = mock(Embedding.class);
        when(embedding.embedding()).thenReturn(List.of(0.1f, 0.2f, 0.3f));
        when(response.data()).thenReturn(List.of(embedding));
        when(embeddingService.create(any(EmbeddingCreateParams.class))).thenReturn(response);

        Map<String, float[]> cacheStore = new ConcurrentHashMap<>();
        EmbeddingCachePort cache = new EmbeddingCachePort() {
            @Override
            public Optional<float[]> get(String sha256Hex) {
                return Optional.ofNullable(cacheStore.get(sha256Hex));
            }

            @Override
            public void put(String sha256Hex, float[] vector) {
                cacheStore.put(sha256Hex, vector);
            }
        };

        OpenAiEmbeddingClient client = new OpenAiEmbeddingClient(sdkClient, "text-embedding-3-small", 3, cache);

        float[] first = client.embed("Hello Yuki").orElseThrow();
        float[] second = client.embed("Hello Yuki").orElseThrow();

        assertThat(first).containsExactly(0.1f, 0.2f, 0.3f);
        assertThat(second).containsExactly(0.1f, 0.2f, 0.3f);
        verify(embeddingService, times(1)).create(any(EmbeddingCreateParams.class));
    }

    @Test
    void forwardsOpenRouterProviderRoutingAndSafeExtraBodyWithoutOverridingCoreFields() {
        OpenAIClient sdkClient = mock(OpenAIClient.class);
        EmbeddingService embeddingService = mock(EmbeddingService.class);
        when(sdkClient.embeddings()).thenReturn(embeddingService);

        CreateEmbeddingResponse response = mock(CreateEmbeddingResponse.class);
        Embedding embedding = mock(Embedding.class);
        when(embedding.embedding()).thenReturn(List.of(0.5f, 0.6f));
        when(response.data()).thenReturn(List.of(embedding));
        when(embeddingService.create(any(EmbeddingCreateParams.class))).thenReturn(response);

        RawJson metadata = new RawJson("""
                {
                  "provider": {
                    "only": ["deepinfra/fp8"],
                    "allow_fallbacks": false
                  },
                  "extraBody": {
                    "model": "should-not-override",
                    "input": "should-not-override",
                    "dimensions": 999,
                    "custom_flag": "ok"
                  }
                }
                """);

        OpenAiEmbeddingClient client = new OpenAiEmbeddingClient(
                sdkClient, "qwen/qwen3-embedding-8b", 2, metadata, EmbeddingCachePort.noop());

        float[] vector = client.embed("Hello OpenRouter").orElseThrow();
        assertThat(vector).containsExactly(0.5f, 0.6f);

        ArgumentCaptor<EmbeddingCreateParams> captor = ArgumentCaptor.forClass(EmbeddingCreateParams.class);
        verify(embeddingService).create(captor.capture());
        EmbeddingCreateParams params = captor.getValue();
        Map<String, JsonValue> additional = params._additionalBodyProperties();

        assertThat(additional).containsKey("provider");
        assertThat(additional).containsKey("custom_flag");
        assertThat(additional).doesNotContainKeys("model", "input", "dimensions");
    }
}
