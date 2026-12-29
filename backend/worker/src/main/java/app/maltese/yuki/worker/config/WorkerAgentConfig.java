package app.maltese.yuki.worker.config;

import app.maltese.yuki.agent.context.ContextAssembler;
import app.maltese.yuki.agent.context.ContextCompactor;
import app.maltese.yuki.agent.context.ContextItemCodec;
import app.maltese.yuki.agent.context.ReminderBuilder;
import app.maltese.yuki.agent.loop.AgentLoopEngine;
import app.maltese.yuki.domain.account.UserAccountRepository;
import app.maltese.yuki.domain.agent.AgentRunRepository;
import app.maltese.yuki.domain.agent.ContextRepository;
import app.maltese.yuki.domain.agent.CoreMemoryDeltaProvider;
import app.maltese.yuki.domain.agent.MediaHydrator;
import app.maltese.yuki.domain.agent.RunCancellationPort;
import app.maltese.yuki.domain.agent.WsEventPublisher;
import app.maltese.yuki.domain.assistant.AssistantRepository;
import app.maltese.yuki.domain.browser.BrowserLockPort;
import app.maltese.yuki.domain.browser.BrowserTakeoverRepository;
import app.maltese.yuki.domain.catalog.ModelCatalogRepository;
import org.springframework.beans.factory.ObjectProvider;
import app.maltese.yuki.domain.llm.LlmClient;
import app.maltese.yuki.domain.settings.SystemSettingsRepository;
import app.maltese.yuki.domain.tool.ToolDispatcher;
import app.maltese.yuki.worker.temporal.AssistantLoopActivities;
import app.maltese.yuki.worker.temporal.AssistantLoopActivitiesImpl;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;

@Configuration
public class WorkerAgentConfig {

    @Bean
    public ContextAssembler contextAssembler(
            ContextRepository contextRepository,
            ContextItemCodec codec,
            MediaHydrator mediaHydrator) {
        return new ContextAssembler(contextRepository, codec, mediaHydrator);
    }

    @Bean
    public ReminderBuilder reminderBuilder(CoreMemoryDeltaProvider coreMemoryDeltaProvider) {
        return new ReminderBuilder(coreMemoryDeltaProvider);
    }

    @Bean
    public ContextCompactor contextCompactor(
            LlmClient llmClient,
            ContextRepository contextRepository,
            AssistantRepository assistantRepository,
            CoreMemoryDeltaProvider coreMemoryDeltaProvider,
            ContextItemCodec codec,
            SystemSettingsRepository systemSettingsRepository) {
        return new ContextCompactor(
                llmClient, contextRepository, assistantRepository, coreMemoryDeltaProvider, codec,
                systemSettingsRepository);
    }

    @Bean
    public AgentLoopEngine agentLoopEngine(
            AssistantRepository assistantRepository,
            UserAccountRepository userAccountRepository,
            AgentRunRepository agentRunRepository,
            ContextRepository contextRepository,
            ContextAssembler contextAssembler,
            ReminderBuilder reminderBuilder,
            ContextCompactor contextCompactor,
            LlmClient llmClient,
            ToolDispatcher toolDispatcher,
            WsEventPublisher wsPublisher,
            RunCancellationPort cancellationPort,
            ContextItemCodec codec,
            ObjectMapper mapper,
            Clock clock,
            SystemSettingsRepository systemSettingsRepository,
            ModelCatalogRepository modelCatalogRepository,
            ObjectProvider<BrowserLockPort> browserLockPortProvider) {
        return new AgentLoopEngine(
                assistantRepository,
                userAccountRepository,
                agentRunRepository,
                contextRepository,
                contextAssembler,
                reminderBuilder,
                contextCompactor,
                llmClient,
                toolDispatcher,
                wsPublisher,
                cancellationPort,
                codec,
                mapper,
                clock,
                systemSettingsRepository,
                modelCatalogRepository,
                browserLockPortProvider.getIfAvailable(BrowserLockPort::inMemory));
    }

    @Bean
    public AssistantLoopActivities assistantLoopActivities(
            AgentLoopEngine engine,
            AgentRunRepository agentRunRepository,
            AssistantRepository assistantRepository,
            ContextAssembler contextAssembler,
            ContextCompactor contextCompactor,
            WsEventPublisher wsPublisher,
            RunCancellationPort cancellationPort,
            ObjectMapper mapper,
            SystemSettingsRepository systemSettingsRepository,
            ObjectProvider<BrowserLockPort> browserLockPortProvider,
            ObjectProvider<BrowserTakeoverRepository> takeoverRepositoryProvider) {
        return new AssistantLoopActivitiesImpl(
                engine,
                agentRunRepository,
                assistantRepository,
                contextAssembler,
                contextCompactor,
                wsPublisher,
                cancellationPort,
                mapper,
                systemSettingsRepository,
                browserLockPortProvider.getIfAvailable(BrowserLockPort::inMemory),
                takeoverRepositoryProvider.getIfAvailable());
    }
}
