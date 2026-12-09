package app.maltese.yuki.domain.assistant;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AssistantTemplateRepository {

    List<AssistantTemplate> listEnabled();

    Optional<AssistantTemplate> findById(UUID templateId);
}
