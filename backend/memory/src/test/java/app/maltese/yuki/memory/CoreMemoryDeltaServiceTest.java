package app.maltese.yuki.memory;

import app.maltese.yuki.domain.agent.CoreMemoryDelta;
import app.maltese.yuki.domain.memory.CoreMemoryAuthor;
import app.maltese.yuki.domain.memory.CoreMemoryEntry;
import app.maltese.yuki.domain.memory.CoreMemoryRepository;
import app.maltese.yuki.domain.memory.CoreMemoryRevision;
import app.maltese.yuki.domain.memory.CoreMemorySection;
import app.maltese.yuki.domain.memory.CoreMemoryTree;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CoreMemoryDeltaServiceTest {

    @Test
    void rendersFullBaselineOnRevisionZero() {
        UUID userId = UUID.randomUUID();
        UUID assistantId = UUID.randomUUID();
        UUID sectionId = UUID.randomUUID();
        CoreMemoryRepository repository = mock(CoreMemoryRepository.class);

        when(repository.loadTree(userId, assistantId)).thenReturn(new CoreMemoryTree(assistantId, 3L, List.of(
                new CoreMemorySection(sectionId, userId, assistantId, "profile", "User Profile", "", 0, List.of(
                        new CoreMemoryEntry(UUID.randomUUID(), userId, assistantId, sectionId, "city", "Tokyo", 3L,
                                CoreMemoryAuthor.MAIN_AGENT, Instant.now())), Instant.now()))));

        CoreMemoryDeltaService service = new CoreMemoryDeltaService(repository);
        CoreMemoryDelta baseline = service.loadDelta(userId, assistantId, 0L).orElseThrow();

        assertThat(baseline.baseline()).isTrue();
        assertThat(baseline.toRev()).isEqualTo(3L);
        assertThat(baseline.renderedText()).contains("city: Tokyo");
    }

    @Test
    void rendersIncrementalRevisionsAfterLastInjectedRevision() {
        UUID userId = UUID.randomUUID();
        UUID assistantId = UUID.randomUUID();
        CoreMemoryRepository repository = mock(CoreMemoryRepository.class);

        when(repository.listRevisionsAfter(userId, assistantId, 3L)).thenReturn(List.of(
                new CoreMemoryRevision(4L, userId, assistantId, "profile", "city", "upsert", "Osaka",
                        null, 2, CoreMemoryAuthor.MAIN_AGENT, Instant.now())));

        CoreMemoryDeltaService service = new CoreMemoryDeltaService(repository);
        CoreMemoryDelta delta = service.loadDelta(userId, assistantId, 3L).orElseThrow();

        assertThat(delta.baseline()).isFalse();
        assertThat(delta.toRev()).isEqualTo(4L);
        assertThat(delta.renderedText()).contains("[rev 4] UPSERT profile.city = Osaka");
    }
}
