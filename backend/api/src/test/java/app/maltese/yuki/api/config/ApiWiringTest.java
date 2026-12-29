package app.maltese.yuki.api.config;

import app.maltese.yuki.api.admin.AdminConsoleService;
import app.maltese.yuki.api.assistant.AssistantService;
import app.maltese.yuki.api.assistant.AssistantToolCatalogService;
import app.maltese.yuki.api.auth.AuthService;
import app.maltese.yuki.api.billing.CreditBillingService;
import app.maltese.yuki.api.catalog.CatalogAdminService;
import app.maltese.yuki.api.memory.CoreMemoryService;
import app.maltese.yuki.api.ws.UserWsHub;
import app.maltese.yuki.domain.llm.RateLimitPort;
import app.maltese.yuki.runtime.config.YukiBrowserAutoConfiguration;
import app.maltese.yuki.runtime.config.YukiCoreAutoConfiguration;
import app.maltese.yuki.runtime.config.YukiPersistenceAutoConfiguration;
import app.maltese.yuki.runtime.config.YukiRedisAutoConfiguration;
import app.maltese.yuki.runtime.config.YukiStorageAutoConfiguration;
import app.maltese.yuki.runtime.ratelimit.RedisRpmTpmRateLimiter;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class ApiWiringTest {

    @Test
    void wiresApiConfigsWithSharedRuntimeAutoConfiguration() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        YukiCoreAutoConfiguration.class,
                        YukiRedisAutoConfiguration.class,
                        YukiPersistenceAutoConfiguration.class,
                        YukiStorageAutoConfiguration.class,
                        YukiBrowserAutoConfiguration.class))
                .withUserConfiguration(ApiAuthConfig.class, ApiWebSocketConfig.class, ApiServiceConfig.class)
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(DSLContext.class, () -> mock(DSLContext.class))
                .withBean(StringRedisTemplate.class, () -> mock(StringRedisTemplate.class))
                .withBean(RedisMessageListenerContainer.class, () -> mock(RedisMessageListenerContainer.class))
                .withPropertyValues(
                        "yuki.auth.jwt-secret=0123456789abcdef0123456789abcdef0123456789abcdef",
                        "yuki.workspace.storage=memory",
                        "yuki.browser.enabled=false")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(AuthService.class);
                    assertThat(context).hasSingleBean(AssistantService.class);
                    assertThat(context).hasSingleBean(AssistantToolCatalogService.class);
                    assertThat(context).hasSingleBean(AdminConsoleService.class);
                    assertThat(context).hasSingleBean(CatalogAdminService.class);
                    assertThat(context).hasSingleBean(CreditBillingService.class);
                    assertThat(context).hasSingleBean(CoreMemoryService.class);
                    assertThat(context).hasSingleBean(UserWsHub.class);
                    assertThat(context.getBean(RateLimitPort.class))
                            .isInstanceOf(RedisRpmTpmRateLimiter.class);
                });
    }
}
