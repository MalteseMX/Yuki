package app.maltese.yuki.runtime.cache;

import app.maltese.yuki.common.redis.RedisKeys;
import app.maltese.yuki.domain.catalog.ModelCatalogRepository;
import app.maltese.yuki.domain.catalog.ModelPrice;
import app.maltese.yuki.domain.catalog.ModelProvider;
import app.maltese.yuki.domain.catalog.NewModelPrice;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CachedModelCatalogRepositoryTest {

    @Test
    void cachesProvidersAndPricesInCaffeineBindsMetricsAndPublishesInvalidationOnWrite() {
        ModelCatalogRepository delegate = mock(ModelCatalogRepository.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        RedisKeys keys = RedisKeys.of("test");
        CacheInvalidationPublisher publisher = new CacheInvalidationPublisher(redis, keys, new ObjectMapper());

        ModelProvider provider = new ModelProvider(
                UUID.randomUUID(), "openai-main", "openai_responses", "https://api.openai.com/v1",
                "enc", "v1", 100, 1, true, 60, 100_000, Instant.now(), Instant.now());
        ModelPrice price = new ModelPrice(
                UUID.randomUUID(), "gpt-5", 1_000_000L, 250_000L, 4_000_000L, Instant.now(), Instant.now());

        when(delegate.listEnabledProviders()).thenReturn(List.of(provider));
        when(delegate.findActivePrice(eq("gpt-5"), any())).thenReturn(Optional.of(price));
        when(delegate.createPrice(any())).thenReturn(price);

        CachedModelCatalogRepository cachedCatalog = new CachedModelCatalogRepository(
                delegate, publisher, Duration.ofSeconds(60), Duration.ofMinutes(5));
        SimpleMeterRegistry meters = new SimpleMeterRegistry();
        cachedCatalog.bindMetrics(meters);

        assertThat(cachedCatalog.listEnabledProviders()).hasSize(1);
        assertThat(cachedCatalog.listEnabledProviders()).hasSize(1);
        verify(delegate, times(1)).listEnabledProviders();

        assertThat(cachedCatalog.findActivePrice("gpt-5", Instant.now())).isPresent();
        assertThat(cachedCatalog.findActivePrice("gpt-5", Instant.now())).isPresent();
        verify(delegate, times(1)).findActivePrice(eq("gpt-5"), any());

        cachedCatalog.createPrice(new NewModelPrice("gpt-5", 1_200_000L, 300_000L, 4_500_000L, Instant.now()));
        verify(redis, times(1)).convertAndSend(eq(keys.cacheInvalidateChannel()), anyString());

        assertThat(cachedCatalog.findActivePrice("gpt-5", Instant.now())).isPresent();
        verify(delegate, times(2)).findActivePrice(eq("gpt-5"), any());
        assertThat(meters.find("cache.gets").tag("cache", "yuki_model_providers").functionCounters()).isNotEmpty();
    }
}
