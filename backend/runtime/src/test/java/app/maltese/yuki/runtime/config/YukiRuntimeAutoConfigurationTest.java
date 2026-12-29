package app.maltese.yuki.runtime.config;

import app.maltese.yuki.domain.billing.CreditService;
import app.maltese.yuki.common.redis.RedisKeys;
import app.maltese.yuki.domain.agent.RunCancellationPort;
import app.maltese.yuki.domain.agent.WsEventPublisher;
import app.maltese.yuki.domain.browser.BrowserProvider;
import app.maltese.yuki.domain.browser.BrowserTicketStore;
import app.maltese.yuki.domain.llm.RateLimitPort;
import app.maltese.yuki.domain.media.MediaStoragePort;
import app.maltese.yuki.domain.workspace.ObjectStoragePort;
import app.maltese.yuki.execution.browser.BrowserConfig;
import app.maltese.yuki.execution.browser.DisabledBrowserProvider;
import app.maltese.yuki.execution.media.InMemoryMediaStorage;
import app.maltese.yuki.execution.workspace.InMemoryObjectStorage;
import app.maltese.yuki.runtime.browser.RedisBrowserTicketStore;
import app.maltese.yuki.runtime.cache.CachedModelCatalogRepository;
import app.maltese.yuki.runtime.cache.CachedSystemSettingsRepository;
import app.maltese.yuki.runtime.ratelimit.RedisRpmTpmRateLimiter;
import app.maltese.yuki.runtime.stream.RedisRunCancellationPort;
import app.maltese.yuki.runtime.stream.RedisWsEventPublisher;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class YukiRuntimeAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    YukiCoreAutoConfiguration.class,
                    YukiRedisAutoConfiguration.class,
                    YukiPersistenceAutoConfiguration.class,
                    YukiStorageAutoConfiguration.class,
                    YukiBrowserAutoConfiguration.class))
            .withBean(ObjectMapper.class, ObjectMapper::new)
            .withBean(DSLContext.class, () -> mock(DSLContext.class))
            .withBean(StringRedisTemplate.class, () -> mock(StringRedisTemplate.class))
            .withBean(RedisMessageListenerContainer.class, () -> mock(RedisMessageListenerContainer.class));

    @Test
    void registersSharedRedisAdaptersRepositoriesStorageAndBrowserDefaults() {
        contextRunner
                .withPropertyValues(
                        "yuki.env=staging",
                        "yuki.security.credential-key=b2c3d4e5f6g7h8i9j0k1l2m3n4o5p6q7r8s9t0u1v2w=",
                        "spring.data.redis.password=staging-redis-secret",
                        "yuki.workspace.storage=memory",
                        "yuki.s3.endpoint=http://rustfs:9000",
                        "yuki.s3.access-key=key1",
                        "yuki.s3.secret-key=sec1",
                        "yuki.s3.bucket=yuki-main",
                        "yuki.browser.enabled=false")
                .run(context -> {
                    assertThat(context).hasSingleBean(RedisKeys.class);
                    assertThat(context.getBean(RedisKeys.class).cacheInvalidateChannel())
                            .isEqualTo("yuki:staging:cache:invalidate");

                    assertThat(context.getBean(RateLimitPort.class))
                            .isInstanceOf(RedisRpmTpmRateLimiter.class);
                    assertThat(context.getBean(WsEventPublisher.class))
                            .isInstanceOf(RedisWsEventPublisher.class);
                    assertThat(context.getBean(RunCancellationPort.class))
                            .isInstanceOf(RedisRunCancellationPort.class);
                    assertThat(context.getBean(BrowserTicketStore.class))
                            .isInstanceOf(RedisBrowserTicketStore.class);

                    assertThat(context).hasSingleBean(CachedModelCatalogRepository.class);
                    assertThat(context).hasSingleBean(CachedSystemSettingsRepository.class);
                    assertThat(context).hasSingleBean(CreditService.class);

                    assertThat(context.getBean(MediaStoragePort.class))
                            .isInstanceOf(InMemoryMediaStorage.class);
                    assertThat(context.getBean(ObjectStoragePort.class))
                            .isInstanceOf(InMemoryObjectStorage.class);

                    BrowserConfig browserConfig = context.getBean(BrowserConfig.class);
                    assertThat(browserConfig.enabled()).isFalse();
                    assertThat(browserConfig.restic().s3Endpoint()).isEqualTo("http://rustfs:9000");
                    assertThat(browserConfig.restic().bucket()).isEqualTo("yuki-main");
                    assertThat(browserConfig.restic().accessKey()).isEqualTo("key1");
                    assertThat(context.getBean(BrowserProvider.class))
                            .isInstanceOf(DisabledBrowserProvider.class);
                });
    }

    @Test
    void resolvesDedicatedBucketsWhenConfiguredSeparately() {
        YukiStorageProperties props = new YukiStorageProperties();
        props.setBucket("yuki-default");
        assertThat(props.resolveMediaBucket()).isEqualTo("yuki-default");
        assertThat(props.resolveWorkspaceBucket()).isEqualTo("yuki-default");
        assertThat(props.resolveArchiveBucket()).isEqualTo("yuki-default");

        props.setMediaBucket("yuki-media");
        props.setWorkspaceBucket("yuki-ws");
        props.setArchiveBucket("yuki-cold");
        assertThat(props.resolveMediaBucket()).isEqualTo("yuki-media");
        assertThat(props.resolveWorkspaceBucket()).isEqualTo("yuki-ws");
        assertThat(props.resolveArchiveBucket()).isEqualTo("yuki-cold");
    }

    @Test
    void buildsRedisListenerContainerWithConnectionFactory() {
        RedisConnectionFactory factory = mock(RedisConnectionFactory.class);
        RedisMessageListenerContainer container =
                new YukiRedisAutoConfiguration().yukiRedisListenerContainer(factory);
        assertThat(container.getConnectionFactory()).isSameAs(factory);
    }
}
