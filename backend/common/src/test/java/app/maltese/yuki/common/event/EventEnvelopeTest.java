package app.maltese.yuki.common.event;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class EventEnvelopeTest {

    @Test
    void roundTripsAllEventTypeWireValues() {
        EventEnvelope<String> envelope = new EventEnvelope<>(
                UUID.randomUUID(),
                EventType.ASSISTANT_MESSAGE_CREATED,
                SchemaVersion.V1,
                Instant.now(),
                EventProducer.DEBEZIUM,
                UUID.randomUUID(),
                "00-trace",
                "{}");

        assertThat(envelope.eventType().wireValue()).isEqualTo("assistant.message.created");
        for (EventType type : EventType.values()) {
            assertThat(EventType.fromWireValue(type.wireValue())).isEqualTo(type);
        }
    }
}
