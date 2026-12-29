package app.maltese.yuki.runtime.config;

import app.maltese.yuki.common.redis.RedisKeys;
import app.maltese.yuki.domain.agent.RunCancellationPort;
import app.maltese.yuki.domain.agent.WsEventPublisher;
import app.maltese.yuki.domain.browser.BrowserLockPort;
import app.maltese.yuki.domain.browser.BrowserTicketStore;
import app.maltese.yuki.domain.llm.RateLimitPort;
import app.maltese.yuki.domain.media.EphemeralMediaStore;
import app.maltese.yuki.runtime.browser.RedisBrowserLockPort;
import app.maltese.yuki.runtime.browser.RedisBrowserTicketStore;
import app.maltese.yuki.runtime.cache.CacheInvalidationPublisher;
import app.maltese.yuki.runtime.media.RedisEphemeralMediaStore;
import app.maltese.yuki.runtime.ratelimit.RedisRpmTpmRateLimiter;
import app.maltese.yuki.runtime.stream.RedisRunCancellationPort;
import app.maltese.yuki.runtime.stream.RedisWsEventPublisher;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;

/**
 * Shared Redis-backed infrastructure adapters (distributed RPM/TPM rate limiter, WS fan-out
 * publisher, run cancellation flag, browser ticket store, and cache invalidation publisher)
 * for both {@code api} and {@code worker}.
 */
@AutoConfiguration(
        afterName = {
                "org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration",
                "org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration"
        },
        after = YukiCoreAutoConfiguration.class)
public class YukiRedisAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBean(StringRedisTemplate.class)
    public CacheInvalidationPublisher cacheInvalidationPublisher(
            StringRedisTemplate redis,
            RedisKeys keys,
            ObjectMapper mapper) {
        return new CacheInvalidationPublisher(redis, keys, mapper);
    }

    @Bean
    @ConditionalOnMissingBean(RateLimitPort.class)
    @ConditionalOnBean(StringRedisTemplate.class)
    public RateLimitPort rateLimitPort(StringRedisTemplate redis, RedisKeys keys) {
        return new RedisRpmTpmRateLimiter(redis, keys);
    }

    @Bean
    @ConditionalOnMissingBean(WsEventPublisher.class)
    @ConditionalOnBean(StringRedisTemplate.class)
    public WsEventPublisher wsEventPublisher(
            StringRedisTemplate redis,
            RedisKeys keys,
            ObjectMapper mapper,
            Clock clock) {
        return new RedisWsEventPublisher(redis, keys, mapper, clock);
    }

    @Bean
    @ConditionalOnMissingBean(RunCancellationPort.class)
    @ConditionalOnBean(StringRedisTemplate.class)
    public RunCancellationPort runCancellationPort(StringRedisTemplate redis, RedisKeys keys) {
        return new RedisRunCancellationPort(redis, keys);
    }

    @Bean
    @ConditionalOnMissingBean(BrowserTicketStore.class)
    @ConditionalOnBean(StringRedisTemplate.class)
    public BrowserTicketStore browserTicketStore(
            StringRedisTemplate redis,
            RedisKeys keys,
            ObjectMapper mapper,
            Clock clock) {
        return new RedisBrowserTicketStore(redis, keys, mapper, clock);
    }

    @Bean
    @ConditionalOnMissingBean(BrowserLockPort.class)
    @ConditionalOnBean(StringRedisTemplate.class)
    public BrowserLockPort browserLockPort(StringRedisTemplate redis, RedisKeys keys) {
        return new RedisBrowserLockPort(redis, keys);
    }

    @Bean
    @ConditionalOnMissingBean(EphemeralMediaStore.class)
    @ConditionalOnBean(StringRedisTemplate.class)
    public EphemeralMediaStore ephemeralMediaStore(
            StringRedisTemplate redis,
            RedisKeys keys,
            ObjectMapper mapper) {
        return new RedisEphemeralMediaStore(redis, keys, mapper);
    }

    @Bean
    @Primary
    @ConditionalOnMissingBean
    @ConditionalOnBean(RedisConnectionFactory.class)
    public RedisMessageListenerContainer yukiRedisListenerContainer(RedisConnectionFactory connectionFactory) {
        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        container.setConnectionFactory(connectionFactory);
        return container;
    }
}
