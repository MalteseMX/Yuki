package app.maltese.yuki.persistence;

import app.maltese.yuki.domain.outbox.OutboxEvent;
import app.maltese.yuki.domain.outbox.OutboxRepository;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import org.jooq.DSLContext;

import static app.maltese.yuki.persistence.jooq.tables.OutboxEvents.OUTBOX_EVENTS;

/**
 * Debezium CDC Outbox writer using the zero-bloat same-transaction INSERT + DELETE pattern.
 *
 * <p>PostgreSQL logical replication ({@code pgoutput}) records the INSERT in the WAL stream for
 * Debezium's Outbox EventRouter, while the immediate DELETE keeps {@code outbox_events} at 0 rows.
 */
public final class JooqOutboxRepository implements OutboxRepository {

    private final DSLContext dsl;

    public JooqOutboxRepository(DSLContext dsl) {
        this.dsl = DomainPreconditions.requireNonNull(dsl, "dsl");
    }

    @Override
    public void publish(OutboxEvent event) {
        DomainPreconditions.requireNonNull(event, "event");
        dsl.transaction(cfg -> {
            DSLContext tx = cfg.dsl();
            tx.insertInto(OUTBOX_EVENTS)
                    .set(OUTBOX_EVENTS.ID, event.id())
                    .set(OUTBOX_EVENTS.AGGREGATE_TYPE, event.aggregateType())
                    .set(OUTBOX_EVENTS.AGGREGATE_ID, event.aggregateId())
                    .set(OUTBOX_EVENTS.PARTITION_KEY, event.partitionKey())
                    .set(OUTBOX_EVENTS.EVENT_TYPE, event.eventType().wireValue())
                    .set(OUTBOX_EVENTS.SCHEMA_VERSION, event.schemaVersion())
                    .set(OUTBOX_EVENTS.USER_ID, event.userId())
                    .set(OUTBOX_EVENTS.TRACE_ID, event.traceId())
                    .set(OUTBOX_EVENTS.PAYLOAD, event.payload())
                    .execute();

            tx.deleteFrom(OUTBOX_EVENTS)
                    .where(OUTBOX_EVENTS.ID.eq(event.id()))
                    .execute();
        });
    }
}
