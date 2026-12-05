package app.maltese.yuki.common.event;

/**
 * Logical producer that emitted an {@link EventEnvelope}.
 */
public enum EventProducer {
    API("api"),
    WORKER("worker"),
    DEBEZIUM("debezium");

    private final String wireValue;

    EventProducer(String wireValue) {
        this.wireValue = wireValue;
    }

    public String wireValue() {
        return wireValue;
    }
}
