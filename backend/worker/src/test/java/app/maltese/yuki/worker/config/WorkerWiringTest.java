package app.maltese.yuki.worker.config;

import app.maltese.yuki.agent.loop.AgentLoopEngine;
import app.maltese.yuki.domain.llm.LlmClient;
import app.maltese.yuki.domain.llm.RateLimitPort;
import app.maltese.yuki.domain.tool.ProgramRuntimeClient;
import app.maltese.yuki.domain.tool.ToolDispatcher;
import app.maltese.yuki.domain.tool.ToolRegistry;
import app.maltese.yuki.execution.ptc.RunCodeTool;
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

class WorkerWiringTest {

    @Test
    void wiresWorkerConfigsWithRealRedisRateLimiterAndPtcToolWithoutMutationHack() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        YukiCoreAutoConfiguration.class,
                        YukiRedisAutoConfiguration.class,
                        YukiPersistenceAutoConfiguration.class,
                        YukiStorageAutoConfiguration.class,
                        YukiBrowserAutoConfiguration.class))
                .withUserConfiguration(
                        WorkerTelemetryConfig.class,
                        WorkerLlmConfig.class,
                        WorkerMemoryConfig.class,
                        WorkerToolConfig.class,
                        WorkerAgentConfig.class)
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(DSLContext.class, () -> mock(DSLContext.class))
                .withBean(StringRedisTemplate.class, () -> mock(StringRedisTemplate.class))
                .withBean(RedisMessageListenerContainer.class, () -> mock(RedisMessageListenerContainer.class))
                .withBean(ProgramRuntimeClient.class, () -> mock(ProgramRuntimeClient.class))
                .withPropertyValues(
                        "yuki.workspace.storage=memory",
                        "yuki.browser.enabled=false",
                        "yuki.neo4j.enabled=false")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(RateLimitPort.class))
                            .isInstanceOf(RedisRpmTpmRateLimiter.class);
                    assertThat(context).hasSingleBean(LlmClient.class);
                    assertThat(context).hasSingleBean(AgentLoopEngine.class);
                    assertThat(context).hasSingleBean(ToolDispatcher.class);
                    ToolRegistry registry = context.getBean(ToolRegistry.class);
                    assertThat(registry.find(RunCodeTool.TOOL_NAME)).isPresent();
                });
    }
}
