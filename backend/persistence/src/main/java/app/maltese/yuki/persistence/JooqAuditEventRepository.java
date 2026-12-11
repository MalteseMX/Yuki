package app.maltese.yuki.persistence;

import app.maltese.yuki.domain.audit.AuditEvent;
import app.maltese.yuki.domain.audit.AuditEventRepository;
import app.maltese.yuki.domain.audit.NewAuditEvent;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.persistence.jooq.tables.records.AuditEventsRecord;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;

import java.util.List;
import java.util.UUID;

import static app.maltese.yuki.persistence.jooq.tables.AuditEvents.AUDIT_EVENTS;

public final class JooqAuditEventRepository implements AuditEventRepository {

    private final DSLContext dsl;

    public JooqAuditEventRepository(DSLContext dsl) {
        this.dsl = DomainPreconditions.requireNonNull(dsl, "dsl");
    }

    @Override
    public AuditEvent record(NewAuditEvent event) {
        DomainPreconditions.requireNonNull(event, "event");
        AuditEventsRecord rec = dsl.insertInto(AUDIT_EVENTS)
                .set(AUDIT_EVENTS.ID, event.id())
                .set(AUDIT_EVENTS.USER_ID, event.userId())
                .set(AUDIT_EVENTS.ACTOR_TYPE, event.actorType())
                .set(AUDIT_EVENTS.ACTOR_ID, event.actorId())
                .set(AUDIT_EVENTS.CATEGORY, event.category())
                .set(AUDIT_EVENTS.ACTION, event.action())
                .set(AUDIT_EVENTS.SEVERITY, event.severity())
                .set(AUDIT_EVENTS.OUTCOME, event.outcome())
                .set(AUDIT_EVENTS.RESOURCE_TYPE, event.resourceType())
                .set(AUDIT_EVENTS.RESOURCE_ID, event.resourceId())
                .set(AUDIT_EVENTS.METADATA_JSON, JooqSupport.toJsonb(event.metadataJson(), "{}"))
                .returning()
                .fetchSingle();
        return map(rec);
    }

    @Override
    public List<AuditEvent> listRecent(UUID userIdFilter, String categoryFilter, int limit) {
        int bounded = Math.max(1, Math.min(200, limit));
        Condition where = DSL.trueCondition();
        if (userIdFilter != null) {
            where = where.and(AUDIT_EVENTS.USER_ID.eq(userIdFilter));
        }
        if (categoryFilter != null && !categoryFilter.isBlank()) {
            where = where.and(AUDIT_EVENTS.CATEGORY.eq(categoryFilter.trim()));
        }
        return dsl.selectFrom(AUDIT_EVENTS)
                .where(where)
                .orderBy(AUDIT_EVENTS.OCCURRED_AT.desc())
                .limit(bounded)
                .fetch(JooqAuditEventRepository::map);
    }

    private static AuditEvent map(AuditEventsRecord r) {
        return new AuditEvent(
                r.getId(),
                r.getUserId(),
                r.getActorType(),
                r.getActorId(),
                r.getCategory(),
                r.getAction(),
                r.getSeverity(),
                r.getOutcome(),
                r.getResourceType(),
                r.getResourceId(),
                r.getMetadataJson() == null ? "{}" : r.getMetadataJson().data(),
                JooqSupport.toInstant(r.getOccurredAt()));
    }
}
