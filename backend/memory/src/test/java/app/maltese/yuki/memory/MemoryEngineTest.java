package app.maltese.yuki.memory;

import app.maltese.yuki.domain.agent.CoreMemoryDelta;
import app.maltese.yuki.domain.memory.CoreMemoryAuthor;
import app.maltese.yuki.domain.memory.CoreMemoryEntry;
import app.maltese.yuki.domain.memory.CoreMemoryRepository;
import app.maltese.yuki.domain.memory.CoreMemoryRevision;
import app.maltese.yuki.domain.memory.CoreMemorySection;
import app.maltese.yuki.domain.memory.CoreMemoryTree;
import com.openai.client.OpenAIClient;
import com.openai.models.embeddings.CreateEmbeddingResponse;
import com.openai.models.embeddings.Embedding;
import com.openai.models.embeddings.EmbeddingCreateParams;
import com.openai.services.blocking.EmbeddingService;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MemoryEngineTest {

    @Test
    void coreMemoryDeltaRendersBaselineOnRevZeroAndIncrementalDeltaAfterward() {
        UUID uid = UUID.randomUUID();
        UUID aid = UUID.randomUUID();
        UUID secId = UUID.randomUUID();
        CoreMemoryRepository repo = mock(CoreMemoryRepository.class);

        when(repo.loadTree(uid, aid)).thenReturn(new CoreMemoryTree(aid, 3L, List.of(
                new CoreMemorySection(secId, uid, aid, "profile", "User Profile", "", 0, List.of(
                        new CoreMemoryEntry(UUID.randomUUID(), uid, aid, secId, "city", "Tokyo", 3L,
                                CoreMemoryAuthor.MAIN_AGENT, Instant.now())), Instant.now()))));
        when(repo.listRevisionsAfter(uid, aid, 3L)).thenReturn(List.of(
                new CoreMemoryRevision(4L, uid, aid, "profile", "city", "upsert", "Osaka",
                        null, 2, CoreMemoryAuthor.MAIN_AGENT, Instant.now())));

        CoreMemoryDeltaService svc = new CoreMemoryDeltaService(repo);
        CoreMemoryDelta baseline = svc.loadDelta(uid, aid, 0L).orElseThrow();
        assertThat(baseline.baseline()).isTrue();
        assertThat(baseline.toRev()).isEqualTo(3L);
        assertThat(baseline.renderedText()).contains("city: Tokyo");

        CoreMemoryDelta delta = svc.loadDelta(uid, aid, 3L).orElseThrow();
        assertThat(delta.baseline()).isFalse();
        assertThat(delta.toRev()).isEqualTo(4L);
        assertThat(delta.renderedText()).contains("[rev 4] UPSERT profile.city = Osaka");
    }

    @Test
    void openAiEmbeddingClientUsesOfficialSdkAndCachesBySha256() {
        OpenAIClient sdkClient = mock(OpenAIClient.class);
        EmbeddingService embeddingService = mock(EmbeddingService.class);
        when(sdkClient.embeddings()).thenReturn(embeddingService);

        CreateEmbeddingResponse resp = mock(CreateEmbeddingResponse.class);
        Embedding emb = mock(Embedding.class);
        when(emb.embedding()).thenReturn(List.of(0.1f, 0.2f, 0.3f));
        when(resp.data()).thenReturn(List.of(emb));
        when(embeddingService.create(any(EmbeddingCreateParams.class))).thenReturn(resp);

        Map<String, float[]> map = new ConcurrentHashMap<>();
        EmbeddingCachePort cache = new EmbeddingCachePort() {
            @Override
            public Optional<float[]> get(String sha256Hex) {
                return Optional.ofNullable(map.get(sha256Hex));
            }

            @Override
            public void put(String sha256Hex, float[] vector) {
                map.put(sha256Hex, vector);
            }
        };

        OpenAiEmbeddingClient client = new OpenAiEmbeddingClient(sdkClient, "text-embedding-3-small", 3, cache);
        float[] first = client.embed("Hello Yuki").orElseThrow();
        float[] second = client.embed("Hello Yuki").orElseThrow();
        assertThat(first).containsExactly(0.1f, 0.2f, 0.3f);
        assertThat(second).containsExactly(0.1f, 0.2f, 0.3f);
        verify(embeddingService, times(1)).create(any(EmbeddingCreateParams.class));
    }
}
