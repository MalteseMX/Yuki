package app.maltese.yuki.domain.outbox;

/**
 * Port for zero-bloat Debezium Outbox EventRouter publishing (same-tx INSERT + DELETE).
 */
public interface OutboxRepository {

    void publish(OutboxEvent event);
}
