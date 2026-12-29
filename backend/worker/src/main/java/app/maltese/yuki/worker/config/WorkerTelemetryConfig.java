package app.maltese.yuki.worker.config;

import app.maltese.yuki.audit.archive.PayloadSanitizer;
import app.maltese.yuki.audit.archive.RustFsArchiveWriter;
import app.maltese.yuki.audit.clickhouse.ClickHouseTelemetryWriter;
import app.maltese.yuki.domain.telemetry.TelemetryPublisher;
import app.maltese.yuki.domain.workspace.ObjectStoragePort;
import app.maltese.yuki.runtime.config.YukiClickHouseProperties;
import app.maltese.yuki.runtime.config.YukiStorageProperties;
import app.maltese.yuki.worker.observability.YukiMetrics;
import app.maltese.yuki.worker.telemetry.ClickHouseTelemetrySinkConsumer;
import app.maltese.yuki.worker.telemetry.KafkaTelemetryPublisher;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.tracing.Tracer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;

@Configuration
public class WorkerTelemetryConfig {

    @Bean
    public YukiMetrics yukiMetrics(ObjectProvider<MeterRegistry> meterRegistryProvider) {
        return new YukiMetrics(meterRegistryProvider.getIfAvailable());
    }

    @Bean
    public TelemetryPublisher workerTelemetryPublisher(
            @Value("${yuki.kafka.telemetry.enabled:false}") boolean enabled,
            ObjectProvider<KafkaTemplate<String, String>> kafkaProvider,
            ObjectProvider<Tracer> tracerProvider,
            ObjectMapper mapper) {
        if (!enabled) {
            return TelemetryPublisher.noop();
        }
        KafkaTemplate<String, String> kafka = kafkaProvider.getIfAvailable();
        if (kafka == null) {
            return TelemetryPublisher.noop();
        }
        return new KafkaTelemetryPublisher(kafka, mapper, tracerProvider.getIfAvailable());
    }

    @Bean
    @ConditionalOnProperty(name = "yuki.clickhouse.enabled", havingValue = "true")
    public ClickHouseTelemetryWriter clickHouseTelemetryWriter(
            YukiClickHouseProperties clickHouse,
            ObjectMapper mapper) {
        return new ClickHouseTelemetryWriter(clickHouse.toClickHouseConfig(), mapper);
    }

    @Bean
    @ConditionalOnProperty(name = "yuki.clickhouse.enabled", havingValue = "true")
    public RustFsArchiveWriter rustFsArchiveWriter(
            ObjectStoragePort storage,
            YukiStorageProperties storageProps,
            ObjectMapper mapper) {
        return new RustFsArchiveWriter(storage, storageProps.resolveArchiveBucket(), new PayloadSanitizer(mapper));
    }

    @Bean
    @ConditionalOnProperty(name = "yuki.clickhouse.enabled", havingValue = "true")
    public ClickHouseTelemetrySinkConsumer clickHouseTelemetrySinkConsumer(
            ClickHouseTelemetryWriter writer,
            ObjectProvider<RustFsArchiveWriter> archiveWriterProvider,
            ObjectProvider<KafkaTemplate<String, String>> kafkaProvider,
            YukiMetrics metrics,
            ObjectMapper mapper,
            Clock clock,
            @Value("${yuki.telemetry.sink.batch-size:200}") int batchSize) {
        return new ClickHouseTelemetrySinkConsumer(
                writer,
                archiveWriterProvider.getIfAvailable(),
                kafkaProvider.getIfAvailable(),
                metrics,
                mapper,
                clock,
                batchSize);
    }
}
