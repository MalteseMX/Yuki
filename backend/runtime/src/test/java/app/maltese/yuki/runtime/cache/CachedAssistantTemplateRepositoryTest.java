package app.maltese.yuki.runtime.cache;

import app.maltese.yuki.domain.assistant.AssistantTemplate;
import app.maltese.yuki.domain.assistant.AssistantTemplateRepository;
import app.maltese.yuki.domain.shared.JsonObject;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CachedAssistantTemplateRepositoryTest {

    @Test
    void servesEnabledTemplatesFromCaffeineAndReloadsAfterInvalidation() {
        AssistantTemplateRepository delegate = mock(AssistantTemplateRepository.class);
        UUID templateId = UUID.randomUUID();
        AssistantTemplate template = new AssistantTemplate(
                templateId, "Researcher", "", "Bio", "Prompt", "gpt-5",
                new JsonObject("{}"), new JsonObject("{}"), 1, true, Instant.now(), Instant.now());
        when(delegate.listEnabled()).thenReturn(List.of(template));
        when(delegate.findById(templateId)).thenReturn(Optional.of(template));

        CachedAssistantTemplateRepository cachedTemplates =
                new CachedAssistantTemplateRepository(delegate, Duration.ofMinutes(5));
        SimpleMeterRegistry meters = new SimpleMeterRegistry();
        cachedTemplates.bindMetrics(meters);

        assertThat(cachedTemplates.listEnabled()).hasSize(1);
        assertThat(cachedTemplates.listEnabled()).hasSize(1);
        verify(delegate, times(1)).listEnabled();

        cachedTemplates.invalidateLocal();
        assertThat(cachedTemplates.listEnabled()).hasSize(1);
        verify(delegate, times(2)).listEnabled();
    }
}
