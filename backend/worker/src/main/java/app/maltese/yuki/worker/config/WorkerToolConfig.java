package app.maltese.yuki.worker.config;

import app.maltese.yuki.common.crypto.CredentialCipher;
import app.maltese.yuki.domain.agent.ContextRepository;
import app.maltese.yuki.domain.agent.WsEventPublisher;
import app.maltese.yuki.domain.assistant.AssistantRepository;
import app.maltese.yuki.domain.audit.AuditEventRepository;
import app.maltese.yuki.domain.browser.BrowserLockPort;
import app.maltese.yuki.domain.browser.BrowserProvider;
import app.maltese.yuki.domain.browser.BrowserSandboxRepository;
import app.maltese.yuki.domain.browser.BrowserTakeoverRepository;
import app.maltese.yuki.domain.catalog.ModelCatalogRepository;
import app.maltese.yuki.domain.media.EphemeralMediaStore;
import app.maltese.yuki.domain.memory.CoreMemoryRepository;
import app.maltese.yuki.domain.memory.MemoryGraphPort;
import app.maltese.yuki.domain.outbox.OutboxRepository;
import app.maltese.yuki.domain.telemetry.TelemetryPublisher;
import app.maltese.yuki.domain.tool.ProgramRuntimeClient;
import app.maltese.yuki.domain.tool.ProgramStepRepository;
import app.maltese.yuki.domain.tool.ToolApprovalRepository;
import app.maltese.yuki.domain.tool.ToolAvcEvaluator;
import app.maltese.yuki.domain.tool.ToolCallRepository;
import app.maltese.yuki.domain.tool.ToolDispatcher;
import app.maltese.yuki.domain.tool.ToolRegistry;
import app.maltese.yuki.domain.tool.ToolReviewer;
import app.maltese.yuki.domain.workspace.WorkspaceFileSystem;
import app.maltese.yuki.execution.browser.BrowserConfig;
import app.maltese.yuki.execution.browser.BrowserTools;
import app.maltese.yuki.execution.mcp.HttpMcpClient;
import app.maltese.yuki.execution.memory.MemoryTools;
import app.maltese.yuki.execution.ptc.GrpcJsRuntimeClient;
import app.maltese.yuki.execution.ptc.ProgramJournal;
import app.maltese.yuki.execution.ptc.RunCodeTool;
import app.maltese.yuki.execution.search.CatalogTavilyConfigSupplier;
import app.maltese.yuki.execution.search.TavilySearchTool;
import app.maltese.yuki.execution.subagent.SpawnSubagentTool;
import app.maltese.yuki.execution.tool.DefaultToolDispatcher;
import app.maltese.yuki.execution.tool.DefaultToolRegistry;
import app.maltese.yuki.execution.tool.SendMessageTool;
import app.maltese.yuki.execution.workspace.WorkspaceTools;
import app.maltese.yuki.runtime.config.YukiBrowserProperties;
import app.maltese.yuki.runtime.config.YukiTavilyProperties;
import app.maltese.yuki.worker.browser.IdleBrowserReaper;
import app.maltese.yuki.worker.observability.OtelTemporalContextPropagator;
import app.maltese.yuki.worker.observability.YukiMetrics;
import app.maltese.yuki.worker.push.ExpoPushDeliveryClient;
import app.maltese.yuki.worker.push.PushDeliveryClient;
import io.micrometer.tracing.Tracer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;

@Configuration
public class WorkerToolConfig {

    @Bean
    public ProgramJournal programJournal(
            ProgramStepRepository stepRepository,
            ToolCallRepository toolCallRepository) {
        return new ProgramJournal(stepRepository, toolCallRepository);
    }

    @Bean
    @ConditionalOnProperty(name = "yuki.ptc.enabled", havingValue = "true")
    public ProgramRuntimeClient programRuntimeClient(
            @Value("${yuki.ptc.js-runtime-address:localhost:50055}") String target,
            ObjectProvider<Tracer> tracerProvider) {
        return new GrpcJsRuntimeClient(
                target,
                () -> OtelTemporalContextPropagator.currentTraceparent(tracerProvider.getIfAvailable()));
    }

    @Bean
    public ToolRegistry workerToolRegistry(
            AssistantRepository assistantRepository,
            CoreMemoryRepository coreMemoryRepository,
            MemoryGraphPort memoryGraphPort,
            ContextRepository contextRepository,
            WsEventPublisher wsPublisher,
            OutboxRepository outboxRepository,
            WorkspaceFileSystem workspaceFileSystem,
            ObjectProvider<EphemeralMediaStore> ephemeralMediaStoreProvider,
            ModelCatalogRepository catalog,
            CredentialCipher cipher,
            BrowserProvider browserProvider,
            ObjectProvider<BrowserTakeoverRepository> takeoverRepositoryProvider,
            ObjectProvider<BrowserLockPort> browserLockPortProvider,
            YukiTavilyProperties tavilyProps,
            ObjectProvider<ProgramRuntimeClient> programRuntimeClientProvider,
            ProgramJournal programJournal,
            ObjectProvider<ToolDispatcher> toolDispatcherProvider,
            ObjectMapper mapper) {
        DefaultToolRegistry registry = new DefaultToolRegistry();
        EphemeralMediaStore ephemeralMediaStore = ephemeralMediaStoreProvider.getIfAvailable(EphemeralMediaStore::noop);
        registry.register(new SendMessageTool(assistantRepository, wsPublisher, outboxRepository, mapper));
        WorkspaceTools.registerAll(registry, workspaceFileSystem, ephemeralMediaStore, mapper);
        MemoryTools.registerAll(registry, coreMemoryRepository, memoryGraphPort, contextRepository, mapper);
        registry.register(new SpawnSubagentTool(mapper));
        if (browserProvider != null && browserProvider.isEnabled()) {
            BrowserTools.createAll(
                    browserProvider,
                    workspaceFileSystem,
                    ephemeralMediaStore,
                    takeoverRepositoryProvider.getIfAvailable(),
                    browserLockPortProvider.getIfAvailable(BrowserLockPort::inMemory),
                    assistantRepository,
                    wsPublisher,
                    mapper).forEach(registry::register);
        }
        registry.register(new TavilySearchTool(
                new CatalogTavilyConfigSupplier(
                        catalog, cipher, mapper, tavilyProps.getApiKey(), tavilyProps.getEndpoint()),
                null,
                mapper));
        ProgramRuntimeClient ptcClient = programRuntimeClientProvider.getIfAvailable();
        if (ptcClient != null) {
            registry.register(new RunCodeTool(
                    ptcClient, programJournal, registry, toolDispatcherProvider::getObject, mapper));
        }
        return registry;
    }

    @Bean
    public ToolDispatcher workerToolDispatcher(
            ToolRegistry registry,
            ToolCallRepository toolCallRepository,
            ObjectProvider<ToolAvcEvaluator> avcEvaluator,
            ObjectProvider<ToolReviewer> reviewer,
            ToolApprovalRepository approvalRepository,
            AssistantRepository assistantRepository,
            WsEventPublisher wsPublisher,
            AuditEventRepository auditRepository,
            HttpMcpClient mcpClient,
            TelemetryPublisher telemetryPublisher,
            YukiMetrics metrics,
            ObjectMapper mapper) {
        return new DefaultToolDispatcher(
                registry,
                toolCallRepository,
                avcEvaluator.getIfAvailable(),
                reviewer.getIfAvailable(),
                approvalRepository,
                assistantRepository,
                wsPublisher,
                auditRepository,
                mcpClient,
                mapper,
                telemetryPublisher,
                metrics::recordToolCall);
    }

    @Bean
    @ConditionalOnProperty(name = "yuki.browser.enabled", havingValue = "true")
    public IdleBrowserReaper idleBrowserReaper(
            BrowserSandboxRepository sandboxRepository,
            BrowserProvider browserProvider,
            BrowserConfig config,
            YukiBrowserProperties browserProps,
            Clock clock) {
        return new IdleBrowserReaper(
                sandboxRepository, browserProvider, config.sandboxTimeout(),
                browserProps.getReaperBatchLimit(), clock);
    }

    @Bean
    public PushDeliveryClient pushDeliveryClient(
            @Value("${yuki.push.enabled:false}") boolean enabled,
            @Value("${yuki.push.expo-url:https://exp.host/--/api/v2/push/send}") String expoUrl,
            @Value("${yuki.push.expo-access-token:}") String accessToken,
            ObjectMapper mapper) {
        if (!enabled) {
            return PushDeliveryClient.noop();
        }
        return new ExpoPushDeliveryClient(expoUrl, accessToken, mapper);
    }
}
