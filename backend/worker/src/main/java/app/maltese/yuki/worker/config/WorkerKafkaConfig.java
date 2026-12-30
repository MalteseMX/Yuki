package app.maltese.yuki.worker.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

@Configuration
public class WorkerKafkaConfig {

    @Bean
    public DefaultErrorHandler kafkaErrorHandler() {
        // Listeners return only after processing or confirmed DLQ delivery. Any remaining
        // exception must retain the source offset until that delivery succeeds.
        DefaultErrorHandler handler = new DefaultErrorHandler(
                new FixedBackOff(1_000L, FixedBackOff.UNLIMITED_ATTEMPTS));
        handler.setAckAfterHandle(false);
        return handler;
    }
}
