package app.maltese.yuki.persistence;

import app.maltese.yuki.common.id.UuidV7;
import app.maltese.yuki.domain.assistant.AssistantTemplate;
import app.maltese.yuki.domain.assistant.AssistantTemplateRepository;
import app.maltese.yuki.domain.assistant.AssistantTemplateUpdate;
import app.maltese.yuki.domain.assistant.NewAssistantTemplate;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.JsonObject;
import app.maltese.yuki.persistence.jooq.tables.records.AssistantTemplatesRecord;
import org.jooq.DSLContext;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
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
    public List<AssistantTemplate> listAll() {
        return dsl.selectFrom(ASSISTANT_TEMPLATES)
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

    @Override
    public AssistantTemplate create(NewAssistantTemplate template) {
        DomainPreconditions.requireNonNull(template, "template");
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        AssistantTemplatesRecord rec = dsl.insertInto(ASSISTANT_TEMPLATES)
                .set(ASSISTANT_TEMPLATES.ID, UuidV7.next())
                .set(ASSISTANT_TEMPLATES.NAME, template.name())
                .set(ASSISTANT_TEMPLATES.AVATAR_URL, template.avatarUrl())
                .set(ASSISTANT_TEMPLATES.BIO, template.bio())
                .set(ASSISTANT_TEMPLATES.SYSTEM_PROMPT, template.systemPrompt())
                .set(ASSISTANT_TEMPLATES.DEFAULT_MODEL_NAME, template.defaultModelName())
                .set(ASSISTANT_TEMPLATES.DEFAULT_MODEL_CONFIG, JooqSupport.toJsonb(template.defaultModelConfig()))
                .set(ASSISTANT_TEMPLATES.DEFAULT_TOOL_CONFIG, JooqSupport.toJsonb(template.defaultToolConfig()))
                .set(ASSISTANT_TEMPLATES.SORT_ORDER, template.sortOrder())
                .set(ASSISTANT_TEMPLATES.ENABLED, template.enabled())
                .set(ASSISTANT_TEMPLATES.CREATED_AT, now)
                .set(ASSISTANT_TEMPLATES.UPDATED_AT, now)
                .returning()
                .fetchSingle();
        return map(rec);
    }

    @Override
    public Optional<AssistantTemplate> update(UUID templateId, AssistantTemplateUpdate update) {
        DomainPreconditions.requireNonNull(templateId, "templateId");
        DomainPreconditions.requireNonNull(update, "update");
        var step = dsl.update(ASSISTANT_TEMPLATES)
                .set(ASSISTANT_TEMPLATES.UPDATED_AT, OffsetDateTime.now(ZoneOffset.UTC));
        if (update.name() != null && !update.name().isBlank()) {
            step = step.set(ASSISTANT_TEMPLATES.NAME, update.name().trim());
        }
        if (update.avatarUrl() != null) {
            step = step.set(ASSISTANT_TEMPLATES.AVATAR_URL, update.avatarUrl().trim());
        }
        if (update.bio() != null) {
            step = step.set(ASSISTANT_TEMPLATES.BIO, update.bio().trim());
        }
        if (update.systemPrompt() != null) {
            step = step.set(ASSISTANT_TEMPLATES.SYSTEM_PROMPT, update.systemPrompt());
        }
        if (update.defaultModelName() != null) {
            step = step.set(ASSISTANT_TEMPLATES.DEFAULT_MODEL_NAME, update.defaultModelName().trim());
        }
        if (update.defaultModelConfig() != null) {
            step = step.set(ASSISTANT_TEMPLATES.DEFAULT_MODEL_CONFIG, JooqSupport.toJsonb(update.defaultModelConfig()));
        }
        if (update.defaultToolConfig() != null) {
            step = step.set(ASSISTANT_TEMPLATES.DEFAULT_TOOL_CONFIG, JooqSupport.toJsonb(update.defaultToolConfig()));
        }
        if (update.sortOrder() != null) {
            step = step.set(ASSISTANT_TEMPLATES.SORT_ORDER, update.sortOrder());
        }
        if (update.enabled() != null) {
            step = step.set(ASSISTANT_TEMPLATES.ENABLED, update.enabled());
        }
        return step.where(ASSISTANT_TEMPLATES.ID.eq(templateId))
                .returning()
                .fetchOptional(JooqAssistantTemplateRepository::map);
    }

    @Override
    public boolean delete(UUID templateId) {
        DomainPreconditions.requireNonNull(templateId, "templateId");
        return dsl.deleteFrom(ASSISTANT_TEMPLATES)
                .where(ASSISTANT_TEMPLATES.ID.eq(templateId))
                .execute() > 0;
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
