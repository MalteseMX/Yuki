package app.maltese.yuki.domain.assistant;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AssistantTemplateRepository {

    List<AssistantTemplate> listEnabled();

    default List<AssistantTemplate> listAll() {
        return listEnabled();
    }

    Optional<AssistantTemplate> findById(UUID templateId);

    default AssistantTemplate create(NewAssistantTemplate template) {
        throw new UnsupportedOperationException("create not supported");
    }

    default Optional<AssistantTemplate> update(UUID templateId, AssistantTemplateUpdate update) {
        throw new UnsupportedOperationException("update not supported");
    }

    default boolean delete(UUID templateId) {
        throw new UnsupportedOperationException("delete not supported");
    }
}
