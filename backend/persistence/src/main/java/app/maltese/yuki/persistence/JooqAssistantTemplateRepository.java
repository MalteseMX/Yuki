package app.maltese.yuki.persistence;

import app.maltese.yuki.domain.assistant.AssistantTemplate;
import app.maltese.yuki.domain.assistant.AssistantTemplateRepository;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.JsonObject;
import app.maltese.yuki.persistence.jooq.tables.records.AssistantTemplatesRecord;
import org.jooq.DSLContext;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static app.maltese.yuki.persistence.jooq.tables.AssistantTemplates.ASSISTANT_TEMPLATES;

public final class JooqAssistantTemplateRepository implements AssistantTemplateRepository {

    private final DSLContext dsl;

    public JooqAssistantTemplateRepository(DSLContext dsl) {
        this.dsl = DomainPreconditions.requireNonNull(dsl, "dsl");
    }

    @Override
    public List<AssistantTemplate> listEnabled() {
        return dsl.selectFrom(ASSISTANT_TEMPLATES)
                .where(ASSISTANT_TEMPLATES.ENABLED.isTrue())
                .orderBy(ASSISTANT_TEMPLATES.SORT_ORDER.asc(), ASSISTANT_TEMPLATES.CREATED_AT.asc())
                .fetch(JooqAssistantTemplateRepository::map);
    }

    @Override
    public Optional<AssistantTemplate> findById(UUID templateId) {
        DomainPreconditions.requireNonNull(templateId, "templateId");
        return dsl.selectFrom(ASSISTANT_TEMPLATES)
                .where(ASSISTANT_TEMPLATES.ID.eq(templateId))
                .fetchOptional(JooqAssistantTemplateRepository::map);
    }

    private static AssistantTemplate map(AssistantTemplatesRecord r) {
        return new AssistantTemplate(
                r.getId(),
                r.getName(),
                r.getAvatarUrl(),
                r.getBio(),
                r.getSystemPrompt(),
                r.getDefaultModelName(),
                JooqSupport.fromJsonb(r.getDefaultModelConfig(), JsonObject.EMPTY_OBJECT),
                JooqSupport.fromJsonb(r.getDefaultToolConfig(), JsonObject.EMPTY_OBJECT),
                r.getSortOrder(),
                Boolean.TRUE.equals(r.getEnabled()),
                JooqSupport.toInstant(r.getCreatedAt()),
                JooqSupport.toInstant(r.getUpdatedAt()));
    }
}
