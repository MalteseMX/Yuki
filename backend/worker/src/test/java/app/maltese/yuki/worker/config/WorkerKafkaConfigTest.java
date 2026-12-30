package app.maltese.yuki.worker.config;

import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.listener.MessageListenerContainer;

import java.util.concurrent.CompletionException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class WorkerKafkaConfigTest {

    @Test
    void keepsFailedDeadLetterDeliveryRetryableBeyondDefaultRetryLimit() {
        DefaultErrorHandler handler = new WorkerKafkaConfig().kafkaErrorHandler();
        ConsumerRecord<String, String> record = new ConsumerRecord<>("source", 0, 0, "key", "value");
        Consumer<?, ?> consumer = mock(Consumer.class);
        MessageListenerContainer container = mock(MessageListenerContainer.class);
        CompletionException failure = new CompletionException(new IllegalStateException("broker unavailable"));

        for (int attempt = 0; attempt < 12; attempt++) {
            assertThat(handler.handleOne(failure, record, consumer, container)).isFalse();
        }
        assertThat(handler.isAckAfterHandle()).isFalse();
    }
}
